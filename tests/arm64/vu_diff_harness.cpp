// SPDX-License-Identifier: GPL-3.0+
// Harness diferencial do VU1: interpretador do upstream (CpuIntVU1) × microVU ARM64 (CpuMicroVU1,
// portado do ARMSX2). Gera microprogramas aleatórios (semente fixa), roda cada um nos dois a partir
// do mesmo estado e compara o estado final.
//
// Roda no PC via qemu-aarch64 (executável estático do NDK): scripts/android/vu-harness.sh
//
// Uso: vu_diff_harness [modo] [programas] [semente]
//   modo: self   — interpretador × interpretador (confere o próprio harness; tem de dar 0 diferenças)
//         int    — só operações inteiras, de memória, cópia e desvio: tudo tem de bater exatamente
//         float  — operações de ponto flutuante (FMAC, DIV/SQRT, EFU) sem desvios
//         mix    — tudo junto
//         cop2   — EE com COP2 em modo macro: JIT do EE (+ iCOP2) × interpretador do EE
//         fpu    — EE com a FPU (COP1): JIT do EE (+ iFPU) × interpretador do EE
// Saída: uma linha por programa divergente (com o programa em hex) e um resumo. Código de saída 0
// quando não há divergência acima da tolerância.

#include "common/Console.h"
#include "Config.h"
#include "Memory.h"
#include "MTVU.h"
#include "VU.h"
#include "VUmicro.h"
#include "VuEfuModel.h"
#include "Counters.h"
#include "IopCounters.h"
#include "R3000A.h"
#include "R5900.h"

#include <cinttypes>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <string>
#include <vector>

#include <sys/syscall.h>
#include <unistd.h>

// O executável é estático e roda fora do Android (qemu): a libandroid não existe. LnxHostSys usa
// ASharedMemory_create para a memória do PS2; aqui ele vira o memfd que a libandroid usa por baixo.
extern "C" int ASharedMemory_create(const char* name, size_t size)
{
	const int fd = static_cast<int>(syscall(__NR_memfd_create, name ? name : "pcsx2", 0));
	if (fd < 0)
		return -1;
	if (ftruncate(fd, static_cast<off_t>(size)) != 0)
	{
		close(fd);
		return -1;
	}
	return fd;
}

namespace
{
	// VU sob teste (VU_HARNESS_VU=0 ou 1; padrão 1).
	int g_vu = 1;
	u32 g_memSize = VU1_MEMSIZE;
	u32 g_progSize = VU1_PROGSIZE;
	u32 g_runBit = 0x100; // VPU_STAT: VU0 roda = bit 0, VU1 roda = bit 8
#define VUX vuRegs[g_vu]
#define VPU_STAT_REG VU0.VI[REG_VPU_STAT].UL
	BaseVUmicroCPU& IntVU() { return g_vu ? static_cast<BaseVUmicroCPU&>(CpuIntVU1) : static_cast<BaseVUmicroCPU&>(CpuIntVU0); }
	BaseVUmicroCPU& RecVU() { return g_vu ? static_cast<BaseVUmicroCPU&>(CpuMicroVU1) : static_cast<BaseVUmicroCPU&>(CpuMicroVU0); }

	// ------------------------------------------------------------------ aleatório (xorshift64*)
	struct Rng
	{
		u64 s;
		explicit Rng(u64 seed) : s(seed ? seed : 0x9E3779B97F4A7C15ull) {}
		u32 next()
		{
			s ^= s >> 12;
			s ^= s << 25;
			s ^= s >> 27;
			return static_cast<u32>((s * 0x2545F4914F6CDD1Dull) >> 32);
		}
		u32 below(u32 n) { return n ? next() % n : 0; }
		bool chance(u32 percent) { return below(100) < percent; }
	};

	enum class Mode
	{
		Self,
		Int,
		Float,
		Mix
	};

	// Um float "comum": sinal, mantissa aleatória, expoente em [-12, 12]. Às vezes zero ou inteiro.
	u32 RandomFloat(Rng& r)
	{
		switch (r.below(16))
		{
			case 0: return 0;
			case 1: return 0x80000000u;
			case 2: return 0x3F800000u; // 1.0
			case 3:
			{
				const float f = static_cast<float>(static_cast<int>(r.below(2000)) - 1000);
				u32 b;
				std::memcpy(&b, &f, 4);
				return b;
			}
			default:
			{
				const u32 sign = r.chance(50) ? 0x80000000u : 0u;
				const u32 exp = 127 + r.below(25) - 12;
				return sign | (exp << 23) | (r.next() & 0x7FFFFFu);
			}
		}
	}

	// ------------------------------------------------------------------ codificação das instruções
	constexpr u32 kUpperNop = 0x000002FFu;
	constexpr u32 kLowerNop = 0x8000033Cu;
	constexpr u32 kEbit = 1u << 30;
	constexpr u32 kIbit = 1u << 31;

	u32 Dest(Rng& r) { return (1 + r.below(15)) << 21; }
	u32 F(u32 reg, u32 shift) { return (reg & 31) << shift; }
	u32 RandVf(Rng& r) { return r.below(32); }
	u32 RandVfDst(Rng& r) { return 1 + r.below(31); }
	u32 RandVi(Rng& r) { return r.below(16); }
	u32 RandViDst(Rng& r) { return 1 + r.below(15); }

	// Operação "LowerOP" de tipo T3 (low 6 bits = 0x3C | sel; índice nos bits 10:6).
	u32 LowerT3(u32 sel, u32 idx) { return 0x80000000u | ((idx & 31) << 6) | 0x3Cu | (sel & 3); }

	struct Pair
	{
		u32 lower;
		u32 upper;
		int writesVfUpper = -1; // VF escrito pela parte de cima (o de baixo não pode escrever o mesmo)
	};

	// VU_HARNESS_OPS: famílias de ponto flutuante a gerar (fmac, div, efu; padrão: todas).
	bool OpsAllow(const char* fam)
	{
		const char* ops = std::getenv("VU_HARNESS_OPS");
		return !ops || std::strstr(ops, fam) != nullptr;
	}

	u32 GenUpper(Rng& r, int* vfWritten)
	{
		*vfWritten = -1;
		if (!OpsAllow("fmac"))
			return kUpperNop;
		const u32 dest = Dest(r);
		const u32 fs = RandVf(r), ft = RandVf(r);
		switch (r.below(5))
		{
			case 0: // ADDbc SUBbc MADDbc MSUBbc MAXbc MINIbc MULbc
			{
				static const u32 base[] = {0x00, 0x04, 0x08, 0x0C, 0x10, 0x14, 0x18};
				const u32 fd = RandVfDst(r);
				*vfWritten = static_cast<int>(fd);
				return dest | F(ft, 16) | F(fs, 11) | F(fd, 6) | (base[r.below(7)] + r.below(4));
			}
			case 1: // q/i: MULq MAXi MULi MINIi ADDq MADDq ADDi MADDi SUBq MSUBq SUBi MSUBi
			{
				const u32 fd = RandVfDst(r);
				*vfWritten = static_cast<int>(fd);
				return dest | F(fs, 11) | F(fd, 6) | (0x1C + r.below(12));
			}
			case 2: // ADD MADD MUL MAX SUB MSUB OPMSUB MINI
			{
				const u32 fd = RandVfDst(r);
				*vfWritten = static_cast<int>(fd);
				const u32 op = 0x28 + r.below(8);
				return (op == 0x2E ? (0xEu << 21) : dest) | F(ft, 16) | F(fs, 11) | F(fd, 6) | op;
			}
			default: // tabela FD: ACC, ITOF/FTOI, ABS, CLIP, OPMULA
			{
				static const u32 idxs[] = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11};
				u32 idx, sel;
				do
				{
					idx = idxs[r.below(12)];
					sel = r.below(4);
				} while ((idx == 10 && sel == 3) || (idx == 11 && sel == 3)); // desconhecido / NOP
				u32 d = dest;
				if ((idx == 7 && sel == 3) || (idx == 11 && sel == 2)) // CLIP, OPMULA
					d = 0xEu << 21;
				if (idx == 4 || idx == 5 || (idx == 7 && sel == 1)) // ITOF, FTOI, ABS escrevem ft
				{
					const u32 t = RandVfDst(r);
					*vfWritten = static_cast<int>(t);
					return d | F(t, 16) | F(fs, 11) | (idx << 6) | 0x3C | sel;
				}
				return d | F(ft, 16) | F(fs, 11) | (idx << 6) | 0x3C | sel;
			}
		}
	}

	// Operações de baixo sem desvio. `vfBlocked` = VF que a de cima escreve neste par.
	u32 GenLower(Rng& r, Mode mode, int vfBlocked)
	{
		auto vfDst = [&]() {
			u32 v;
			do
				v = RandVfDst(r);
			while (static_cast<int>(v) == vfBlocked);
			return v;
		};
		const bool ints = mode == Mode::Int || mode == Mode::Mix;
		const bool floats = mode == Mode::Float || mode == Mode::Mix;
		for (;;)
		{
			switch (r.below(16))
			{
				case 0: // IADD ISUB IAND IOR
					if (!ints) break;
					{
						static const u32 ops[] = {0x30, 0x31, 0x34, 0x35};
						return 0x80000000u | F(RandVi(r), 16) | F(RandVi(r), 11) | F(RandViDst(r), 6) | ops[r.below(4)];
					}
				case 1: // IADDI
					if (!ints) break;
					return 0x80000000u | F(RandViDst(r), 16) | F(RandVi(r), 11) | (r.below(32) << 6) | 0x32;
				case 2: // IADDIU ISUBIU (imm15: bits 24:21 = imm[14:11], 10:0 = imm[10:0])
					if (!ints) break;
					{
						const u32 imm = r.below(0x8000);
						return ((0x08 + r.below(2)) << 25) | ((imm >> 11) << 21) | F(RandViDst(r), 16) | F(RandVi(r), 11) | (imm & 0x7FF);
					}
				case 3: // LQ SQ
					if (!ints) break;
					if (r.chance(50))
						return (0x00u << 25) | Dest(r) | F(vfDst(), 16) | F(RandVi(r), 11) | r.below(0x800);
					return (0x01u << 25) | Dest(r) | F(RandVi(r), 16) | F(RandVf(r), 11) | r.below(0x800);
				case 4: // ILW ISW (um só componente)
					if (!ints) break;
					return ((0x04 + r.below(2)) << 25) | (1u << (21 + r.below(4))) | F(RandViDst(r), 16) | F(RandVi(r), 11) | r.below(0x800);
				case 5: // LQI SQI LQD SQD ILWR ISWR
					if (!ints) break;
					switch (r.below(6))
					{
						case 0: return LowerT3(0, 13) | Dest(r) | F(vfDst(), 16) | F(RandViDst(r), 11);
						case 1: return LowerT3(1, 13) | Dest(r) | F(RandViDst(r), 16) | F(RandVf(r), 11);
						case 2: return LowerT3(2, 13) | Dest(r) | F(vfDst(), 16) | F(RandViDst(r), 11);
						case 3: return LowerT3(3, 13) | Dest(r) | F(RandViDst(r), 16) | F(RandVf(r), 11);
						case 4: return LowerT3(2, 15) | (1u << (21 + r.below(4))) | F(RandViDst(r), 16) | F(RandVi(r), 11);
						default: return LowerT3(3, 15) | (1u << (21 + r.below(4))) | F(RandVi(r), 16) | F(RandVi(r), 11);
					}
				case 6: // MOVE MR32 MFIR MTIR
					if (!ints) break;
					switch (r.below(4))
					{
						case 0: return LowerT3(0, 12) | Dest(r) | F(vfDst(), 16) | F(RandVf(r), 11);
						case 1: return LowerT3(1, 12) | Dest(r) | F(vfDst(), 16) | F(RandVf(r), 11);
						case 2: return LowerT3(1, 15) | Dest(r) | F(vfDst(), 16) | F(RandVi(r), 11);
						default: return LowerT3(0, 15) | (r.below(4) << 21) | F(RandViDst(r), 16) | F(RandVf(r), 11);
					}
				case 7: // flags: FCSET FCAND FCOR FCEQ FCGET FSAND FSEQ FSOR FSSET FMAND FMEQ FMOR
					if (!ints) break;
					switch (r.below(8))
					{
						case 0: return (0x11u << 25) | (r.next() & 0xFFFFFF);
						case 1: return ((0x10 + r.below(4)) << 25) | (r.next() & 0xFFFFFF);
						case 2: return (0x1Cu << 25) | F(RandViDst(r), 16);
						case 3: return ((0x14 + r.below(3)) << 25) | F(RandViDst(r), 16) | (r.next() & 0x7FF) | ((r.below(2)) << 21);
						case 4: return (0x17u << 25) | F(RandViDst(r), 16) | (r.next() & 0x7FF);
						default: return ((0x18 + (r.chance(50) ? 2 : (r.chance(50) ? 3 : 0))) << 25) | F(RandViDst(r), 16) | F(RandVi(r), 11);
					}
				case 8: // RINIT RGET RNEXT RXOR
					if (!ints) break;
					switch (r.below(4))
					{
						case 0: return LowerT3(2, 16) | (r.below(4) << 21) | F(RandVf(r), 11);
						case 1: return LowerT3(1, 16) | Dest(r) | F(vfDst(), 16);
						case 2: return LowerT3(0, 16) | Dest(r) | F(vfDst(), 16);
						default: return LowerT3(3, 16) | (r.below(4) << 21) | F(RandVf(r), 11);
					}
				case 9: // XTOP XITOP (XTOP só existe no VU1)
					if (!ints) break;
					return LowerT3((g_vu == 1 && r.chance(50)) ? 0 : 1, 26) | F(RandViDst(r), 16);
				case 10: // DIV SQRT RSQRT (fsf 22:21, ftf 24:23)
				case 11:
					if (!floats || !OpsAllow("div")) break;
					switch (r.below(3))
					{
						case 0: return LowerT3(0, 14) | (r.below(4) << 23) | (r.below(4) << 21) | F(RandVf(r), 16) | F(RandVf(r), 11);
						case 1: return LowerT3(1, 14) | (r.below(4) << 23) | F(RandVf(r), 16);
						default: return LowerT3(2, 14) | (r.below(4) << 23) | (r.below(4) << 21) | F(RandVf(r), 16) | F(RandVf(r), 11);
					}
				case 12: // WAITQ
					if (!floats || !OpsAllow("div")) break;
					return LowerT3(3, 14);
				case 13: // EFU
					if (!floats || !OpsAllow("efu")) break;
					{
						static const struct { u32 sel, idx; bool fsf; } efu[] = {
							{0, 28, false}, {1, 28, false}, {2, 28, false}, {3, 28, false}, // ESADD ERSADD ELENG ERLENG
							{2, 29, false}, {2, 30, true}, {0, 30, true}, {1, 30, true},     // ESUM ERCPR ESQRT ERSQRT
							{0, 31, true}, {1, 31, true}, {2, 31, true},                     // ESIN EATAN EEXP
							{0, 29, false}, {1, 29, false},                                  // EATANxy EATANxz
						};
						const auto& e = efu[r.below(sizeof(efu) / sizeof(efu[0]))];
						return LowerT3(e.sel, e.idx) | (e.fsf ? (r.below(4) << 21) : 0) | F(RandVf(r), 11);
					}
				case 14: // WAITP MFP
					if (!floats || !OpsAllow("efu")) break;
					if (r.chance(50))
						return LowerT3(3, 30);
					return LowerT3(0, 25) | Dest(r) | F(vfDst(), 16);
				default:
					return kLowerNop;
			}
		}
	}

	std::vector<Pair> GenProgram(Rng& r, Mode mode)
	{
		const char* fixedLen = std::getenv("VU_HARNESS_LEN");
		u32 len = 6 + r.below(48);
		if (fixedLen)
			len = std::max<u32>(2, static_cast<u32>(std::strtoul(fixedLen, nullptr, 0)));
		std::vector<Pair> p(len);
		const bool branches = mode == Mode::Int || mode == Mode::Mix;
		const bool uppers = mode == Mode::Float || mode == Mode::Mix;
		std::vector<bool> noBranch(len, false);
		noBranch[len - 1] = noBranch[len - 2] = true;
		for (u32 i = 0; i < len; i++)
		{
			Pair& pr = p[i];
			int vfw = -1;
			pr.upper = uppers ? GenUpper(r, &vfw) : kUpperNop;
			pr.writesVfUpper = vfw;
			if (uppers && r.chance(8))
			{
				pr.upper |= kIbit;
				pr.lower = RandomFloat(r); // I: a de baixo é o imediato
			}
			else if (branches && !noBranch[i] && i + 3 < len && r.chance(10))
			{
				const u32 maxFwd = len - 2 - (i + 1); // alvo <= len-2 (o par com o E-bit)
				const u32 target = i + 2 + r.below(maxFwd > 1 ? maxFwd - 1 : 1);
				const u32 imm = (target - (i + 1)) & 0x7FF;
				switch (r.below(8))
				{
					case 0: pr.lower = (0x20u << 25) | imm; break;                              // B
					case 1: pr.lower = (0x21u << 25) | F(RandViDst(r), 16) | imm; break;        // BAL
					case 2: pr.lower = (0x28u << 25) | F(RandVi(r), 16) | F(RandVi(r), 11) | imm; break; // IBEQ
					case 3: pr.lower = (0x29u << 25) | F(RandVi(r), 16) | F(RandVi(r), 11) | imm; break; // IBNE
					default: pr.lower = ((0x2C + r.below(4)) << 25) | F(RandVi(r), 11) | imm; break; // IBLTZ.. IBGEZ
				}
				noBranch[i + 1] = true; // delay slot sem desvio
				// Hazard de desvio: o desvio logo depois de uma escrita em VI enxerga o valor antigo.
				// O interpretador do upstream e o microVU do ARMSX2 (que segue o console, como o
				// interpretador reescrito do ARMSX2) divergem nisso de propósito: fora do teste padrão
				// (VU_HARNESS_HAZARDS=1 inclui).
				if (i > 0 && !std::getenv("VU_HARNESS_HAZARDS") && !(p[i - 1].upper & kIbit))
					p[i - 1].lower = kLowerNop;
			}
			else if (i > 0 && noBranch[i] && i < len - 2 && !std::getenv("VU_HARNESS_HAZARDS") &&
					 (p[i - 1].lower >> 25) >= 0x20 && (p[i - 1].lower >> 25) <= 0x2F && !(p[i - 1].upper & kIbit))
			{
				// Delay slot: na execução ele vem logo antes do alvo do desvio, que pode ser outro
				// desvio lendo o VI escrito aqui (o mesmo hazard, dinâmico).
				pr.lower = kLowerNop;
			}
			else
			{
				pr.lower = GenLower(r, mode, vfw);
			}
		}
		// Mesma família de hazard fora dos desvios: FMEQ/FMAND/FMOR leem um VI e, logo depois de uma
		// escrita nele, o interpretador do upstream (latência da ALU inteira) e o microVU divergem.
		if (!std::getenv("VU_HARNESS_HAZARDS"))
			for (u32 i = 1; i < len; i++)
			{
				const u32 op = p[i].lower >> 25;
				if (!(p[i].upper & kIbit) && (op == 0x18 || op == 0x1A || op == 0x1B) && !(p[i - 1].upper & kIbit) &&
					!((p[i - 1].lower >> 25) >= 0x20 && (p[i - 1].lower >> 25) <= 0x2F))
					p[i - 1].lower = kLowerNop;
			}
		p[len - 2].upper |= kEbit;
		return p;
	}

	// ------------------------------------------------------------------ estado
	struct Snapshot
	{
		VURegs regs;
		u32 vpuStat;
		std::unique_ptr<u8[]> mem{new u8[VU1_MEMSIZE]};
		VECTOR otherVF[32];
		REG_VI otherVI[32];
	};

	void Save(Snapshot& s)
	{
		std::memcpy(static_cast<void*>(&s.regs), &VUX, sizeof(VURegs));
		std::memcpy(s.otherVF, vuRegs[1 - g_vu].VF, sizeof(s.otherVF));
		std::memcpy(s.otherVI, vuRegs[1 - g_vu].VI, sizeof(s.otherVI));
		s.vpuStat = VPU_STAT_REG;
		std::memcpy(s.mem.get(), VUX.Mem, g_memSize);
	}

	void Restore(const Snapshot& s)
	{
		u8* const mem = VUX.Mem;
		u8* const micro = VUX.Micro;
		std::memcpy(static_cast<void*>(&VUX), &s.regs, sizeof(VURegs));
		std::memcpy(vuRegs[1 - g_vu].VF, s.otherVF, sizeof(s.otherVF));
		std::memcpy(vuRegs[1 - g_vu].VI, s.otherVI, sizeof(s.otherVI));
		VUX.Mem = mem;
		VUX.Micro = micro;
		VPU_STAT_REG = s.vpuStat;
		std::memcpy(VUX.Mem, s.mem.get(), g_memSize);
	}

	void RandomState(Rng& r)
	{
		for (int i = 0; i < 32; i++)
			for (int j = 0; j < 4; j++)
				VUX.VF[i].UL[j] = RandomFloat(r);
		VUX.VF[0].UL[0] = VUX.VF[0].UL[1] = VUX.VF[0].UL[2] = 0;
		VUX.VF[0].UL[3] = 0x3F800000u;
		for (int j = 0; j < 4; j++)
			VUX.ACC.UL[j] = RandomFloat(r);
		for (int i = 0; i < 32; i++)
			VUX.VI[i].UL = 0;
		for (int i = 1; i < 16; i++)
			VUX.VI[i].UL = r.next() & 0xFFFF;
		VUX.VI[REG_R].UL = 0x3F800000u | (r.next() & 0x7FFFFFu);
		VUX.VI[REG_I].UL = RandomFloat(r);
		VUX.VI[REG_Q].UL = RandomFloat(r);
		VUX.VI[REG_P].UL = RandomFloat(r);
		VUX.q.UL = VUX.VI[REG_Q].UL;
		VUX.p.UL = VUX.VI[REG_P].UL;
		VUX.pending_q = VUX.pending_p = 0;
		for (int j = 0; j < 4; j++)
			VUX.micro_macflags[j] = VUX.micro_clipflags[j] = VUX.micro_statusflags[j] = 0;
		VUX.macflag = VUX.statusflag = VUX.clipflag = 0;
		VUX.branch = VUX.branchpc = VUX.delaybranchpc = 0;
		VUX.takedelaybranch = false;
		VUX.ebit = 0;
		VUX.fmacreadpos = VUX.fmacwritepos = VUX.fmaccount = 0;
		VUX.ialureadpos = VUX.ialuwritepos = VUX.ialucount = 0;
		std::memset(VUX.fmac, 0, sizeof(VUX.fmac));
		std::memset(&VUX.fdiv, 0, sizeof(VUX.fdiv));
		std::memset(&VUX.efu, 0, sizeof(VUX.efu));
		std::memset(VUX.ialu, 0, sizeof(VUX.ialu));
		VUX.VIBackupCycles = 0;
		VUX.VIOldValue = VUX.VIRegNumber = 0;
		for (u32 i = 0; i < g_memSize / 4; i++)
		{
			const u32 v = r.chance(50) ? RandomFloat(r) : (r.next() & 0xFFFF);
			std::memcpy(VUX.Mem + i * 4, &v, 4);
		}
	}

	// Distância em ULPs entre dois floats (sinal-magnitude); ±0 são iguais.
	u32 UlpDiff(u32 a, u32 b)
	{
		if (a == b)
			return 0;
		if ((a & 0x7FFFFFFFu) == 0 && (b & 0x7FFFFFFFu) == 0)
			return 0;
		auto key = [](u32 x) -> s64 { return (x & 0x80000000u) ? -static_cast<s64>(x & 0x7FFFFFFFu) : static_cast<s64>(x); };
		const s64 d = key(a) - key(b);
		return static_cast<u32>(std::min<s64>(d < 0 ? -d : d, 0x7FFFFFFF));
	}

	struct Diff
	{
		u32 hard = 0;      // inteiros/VI/memória ou float além da tolerância
		u32 soft = 0;      // float dentro da tolerância (≠ bit a bit)
		u32 flags = 0;     // STATUS/MAC/CLIP
		u32 maxUlp = 0;
		std::string where; // primeira diferença "dura"
	};

	bool g_listAll = false;

	// Bits dos flags do VU (STATUS, MAC, CLIP) ligados só num dos lados, somados na rodada.
	u32 g_flagOnlyInt[3][32] = {}, g_flagOnlyRec[3][32] = {};
	bool g_flagStats = true;

	void PrintFlagSummary()
	{
		static const char* const regName[3] = {"STATUS", "MAC", "CLIP"};
		for (int f = 0; f < 3; f++)
			for (int b = 0; b < 32; b++)
				if (g_flagOnlyInt[f][b] || g_flagOnlyRec[f][b])
					std::printf("  %s bit %d: só no interpretador=%u, só no JIT=%u\n", regName[f], b, g_flagOnlyInt[f][b], g_flagOnlyRec[f][b]);
	}

	void Note(Diff& d, const char* what, int i, u32 a, u32 b)
	{
		if (g_listAll)
			std::printf("    %s[%d] int=%08x rec=%08x\n", what, i, a, b);
		if (d.where.empty())
		{
			char buf[128];
			std::snprintf(buf, sizeof(buf), "%s[%d] int=%08x rec=%08x", what, i, a, b);
			d.where = buf;
		}
	}

	Diff Compare(const Snapshot& a, const Snapshot& b, u32 ulpTol)
	{
		Diff d;
		auto fl = [&](const char* what, int i, u32 x, u32 y) {
			const u32 u = UlpDiff(x, y);
			if (u == 0)
				return;
			d.maxUlp = std::max(d.maxUlp, u);
			if (u <= ulpTol)
			{
				d.soft++;
				if (g_listAll)
					std::printf("    (%u ULP) %s[%d] int=%08x rec=%08x\n", u, what, i, x, y);
			}
			else
			{
				d.hard++;
				Note(d, what, i, x, y);
			}
		};
		for (int i = 0; i < 32; i++)
			for (int j = 0; j < 4; j++)
				fl("VF", i * 4 + j, a.regs.VF[i].UL[j], b.regs.VF[i].UL[j]);
		for (int j = 0; j < 4; j++)
			fl("ACC", j, a.regs.ACC.UL[j], b.regs.ACC.UL[j]);
		fl("Q", 0, a.regs.VI[REG_Q].UL, b.regs.VI[REG_Q].UL);
		fl("P", 0, a.regs.VI[REG_P].UL, b.regs.VI[REG_P].UL);
		for (int i = 0; i < 16; i++)
			if ((a.regs.VI[i].UL & 0xFFFF) != (b.regs.VI[i].UL & 0xFFFF))
			{
				d.hard++;
				Note(d, "VI", i, a.regs.VI[i].UL, b.regs.VI[i].UL);
			}
		if (a.regs.VI[REG_R].UL != b.regs.VI[REG_R].UL)
		{
			d.hard++;
			Note(d, "R", 0, a.regs.VI[REG_R].UL, b.regs.VI[REG_R].UL);
		}
		if (a.regs.VI[REG_TPC].UL != b.regs.VI[REG_TPC].UL)
		{
			d.hard++;
			Note(d, "TPC", 0, a.regs.VI[REG_TPC].UL, b.regs.VI[REG_TPC].UL);
		}
		int fi = 0;
		for (int f : {REG_STATUS_FLAG, REG_MAC_FLAG, REG_CLIP_FLAG})
			if (fi++, a.regs.VI[f].UL != b.regs.VI[f].UL)
			{
				d.flags++;
				for (int bit = 0; g_flagStats && bit < 32; bit++)
					if (((a.regs.VI[f].UL ^ b.regs.VI[f].UL) >> bit) & 1)
						((a.regs.VI[f].UL >> bit) & 1 ? g_flagOnlyInt : g_flagOnlyRec)[fi - 1][bit]++;
				if (g_listAll)
					std::printf("    flag VI[%d] int=%08x rec=%08x\n", f, a.regs.VI[f].UL, b.regs.VI[f].UL);
			}
		for (u32 i = 0; i < g_memSize / 4; i++)
		{
			u32 x, y;
			std::memcpy(&x, a.mem.get() + i * 4, 4);
			std::memcpy(&y, b.mem.get() + i * 4, 4);
			if (x != y)
				fl("MEM", static_cast<int>(i * 4), x, y);
		}
		return d;
	}

	void Run(BaseVUmicroCPU& cpu, const Snapshot& start, Snapshot& out)
	{
		Restore(start);
		VUX.VI[REG_TPC].UL = 0;
		VPU_STAT_REG |= g_runBit;
		{
			// A thread da CPU roda com o FPCR do EE (VMManager); o microVU só troca para o do VU quando
			// eles diferem (mvuNeedsFPCRUpdate). Sem isto o JIT rodaria com o arredondamento do host.
			const FPControlRegisterBackup fpcr(EmuConfig.Cpu.FPUFPCR);
			cpu.Execute(200000);
		}
		Save(out);
	}

	void LogToStderr(LOGLEVEL level, ConsoleColors, std::string_view msg)
	{
		(void)level;
		std::fprintf(stderr, "[pcsx2] %.*s\n", static_cast<int>(msg.size()), msg.data());
	}
} // namespace

// Modo "efu": cada operação do EFU sobre entradas aleatórias, comparada com VuEfuModel (o modelo
// do console que o microVU do ARMSX2 segue). Mostra, por operação, o desvio máximo em ULP do JIT e
// do interpretador do upstream em relação ao modelo.
static int RunEfuCheck(u32 count, u64 seed)
{
	struct Op { const char* name; u32 sel, idx; bool fsf; u32 (*model)(const u32* v, u32 fsf); };
	static const Op ops[] = {
		{"ESADD", 0, 28, false, [](const u32* v, u32) { return VuEfuModel::SquareSum(v[0], v[1], v[2]); }},
		{"ERSADD", 1, 28, false, [](const u32* v, u32) { return VuEfuModel::RecipSquareSum(v[0], v[1], v[2]); }},
		{"ELENG", 2, 28, false, [](const u32* v, u32) { return VuEfuModel::Length(v[0], v[1], v[2]); }},
		{"ERLENG", 3, 28, false, [](const u32* v, u32) { return VuEfuModel::RecipLength(v[0], v[1], v[2]); }},
		{"ESUM", 2, 29, false, [](const u32* v, u32) { return VuEfuModel::Sum(v[0], v[1], v[2], v[3]); }},
		{"ERCPR", 2, 30, true, [](const u32* v, u32 f) { return VuEfuModel::Recip(v[f]); }},
		{"ESQRT", 0, 30, true, [](const u32* v, u32 f) { return VuEfuModel::Sqrt(v[f]); }},
		{"ERSQRT", 1, 30, true, [](const u32* v, u32 f) { return VuEfuModel::RecipSqrt(v[f]); }},
		{"ESIN", 0, 31, true, [](const u32* v, u32 f) { return VuEfuModel::Sin(v[f]); }},
		{"EATAN", 1, 31, true, [](const u32* v, u32 f) { return VuEfuModel::Atan(v[f]); }},
		{"EEXP", 2, 31, true, [](const u32* v, u32 f) { return VuEfuModel::Exp(v[f]); }},
		{"EATANxy", 0, 29, false, [](const u32* v, u32) { return VuEfuModel::AtanRatio(v[0], v[1]); }},
		{"EATANxz", 1, 29, false, [](const u32* v, u32) { return VuEfuModel::AtanRatio(v[0], v[2]); }},
	};
	Rng r(seed);
	Snapshot start, a, b;
	int bad = 0;
	for (const Op& op : ops)
	{
		u32 maxRec = 0, maxInt = 0, recBad = 0;
		u32 worstIn[4] = {}, worstRec = 0, worstModel = 0, worstFsf = 0;
		for (u32 n = 0; n < count; n++)
		{
			const u32 fsf = op.fsf ? r.below(4) : 0;
			const Pair prog[] = {
				{LowerT3(op.sel, op.idx) | (fsf << 21) | F(1, 11), kUpperNop},
				{LowerT3(3, 30), kUpperNop},                       // WAITP
				{LowerT3(0, 25) | (8u << 21) | F(2, 16), kUpperNop}, // MFP VF2.x
				{kLowerNop, kUpperNop | kEbit},
				{kLowerNop, kUpperNop},
			};
			std::memset(VUX.Micro, 0, g_progSize);
			for (size_t i = 0; i < std::size(prog); i++)
			{
				std::memcpy(VUX.Micro + i * 8, &prog[i].lower, 4);
				std::memcpy(VUX.Micro + i * 8 + 4, &prog[i].upper, 4);
			}
			RecVU().Clear(0, g_progSize);
			RandomState(r);
			// Entradas positivas para as raízes/logaritmos fazerem sentido; o sinal fica nas outras.
			for (int j = 0; j < 4; j++)
				VUX.VF[1].UL[j] = RandomFloat(r) & ((op.idx == 30 || op.idx == 28) ? 0x7FFFFFFFu : ~0u);
			if (op.idx == 31 && op.sel == 0) // ESIN: o console só define |x| <= pi/2
				for (int j = 0; j < 4; j++)
				{
					const float f = (static_cast<float>(r.below(20000)) / 10000.0f - 1.0f) * 1.5707963f;
					std::memcpy(&VUX.VF[1].UL[j], &f, 4);
				}
			if (op.idx == 31 && op.sel == 1) // EATAN: 0..1
				for (int j = 0; j < 4; j++)
				{
					const float f = static_cast<float>(r.below(10000)) / 10000.0f;
					std::memcpy(&VUX.VF[1].UL[j], &f, 4);
				}
			if (op.idx == 31 && op.sel == 2) // EEXP: 0..1
				for (int j = 0; j < 4; j++)
				{
					const float f = static_cast<float>(r.below(10000)) / 10000.0f;
					std::memcpy(&VUX.VF[1].UL[j], &f, 4);
				}
			Save(start);
			Run(IntVU(), start, a);
			Run(RecVU(), start, b);
			const u32 expect = op.model(start.regs.VF[1].UL, fsf);
			const u32 ur = UlpDiff(b.regs.VF[2].UL[0], expect);
			const u32 ui = UlpDiff(a.regs.VF[2].UL[0], expect);
			maxInt = std::max(maxInt, ui);
			if (ur > 2)
				recBad++;
			if (ur > maxRec)
			{
				maxRec = ur;
				std::memcpy(worstIn, start.regs.VF[1].UL, sizeof(worstIn));
				worstRec = b.regs.VF[2].UL[0];
				worstModel = expect;
				worstFsf = fsf;
			}
		}
		std::printf("%-8s JIT x modelo: max %u ULP (%u/%u acima de 2)   interpretador x modelo: max %u ULP\n",
			op.name, maxRec, recBad, count, maxInt);
		if (recBad)
		{
			bad++;
			std::printf("         pior caso: VF1=%08x %08x %08x %08x fsf=%u JIT=%08x modelo=%08x\n",
				worstIn[0], worstIn[1], worstIn[2], worstIn[3], worstFsf, worstRec, worstModel);
		}
	}
	std::printf("RESUMO modo=efu: %d operações com o JIT fora do modelo\n", bad);
	return bad ? 1 : 0;
}

// ------------------------------------------------------------------ modo "cop2" (EE)
// Programas do EE com COP2 em modo macro (VU0 pelo EE), QMTC2/QMFC2/CFC2/CTC2, LQC2/SQC2 e
// algumas instruções inteiras do EE, rodados no JIT do EE (recEeExecuteBlock, com o iCOP2 do
// ARMSX2) e no interpretador do EE passo a passo, a partir do mesmo estado.
s32 recEeExecuteBlock(s32 cycles, u32 park_pc);

namespace
{
	constexpr u32 kEeProgramPc = 0x00100000;
	constexpr u32 kEeParkPc = 0x00180000;
	constexpr u32 kEeDataAddr = 0x00200000; // LQC2/SQC2 base (r16)
	constexpr u32 kEeDataSize = 0x8000;
	constexpr int kEeBaseReg = 16;

	u32 EeGpr(Rng& r)
	{
		u32 g;
		do
			g = 1 + r.below(25);
		while (static_cast<int>(g) == kEeBaseReg);
		return g;
	}

	// Operação "de baixo" em modo macro: mesmo encaixe da LowerOP do micro, com o primário COP2/CO.
	u32 Macro(u32 microLower) { return (microLower & 0x01FFFFFFu) | 0x4A000000u; }

	u32 GenCop2Instr(Rng& r)
	{
		switch (r.below(20))
		{
			case 0: case 1: case 2: case 3: case 4: case 5: // FMAC (parte de cima, sem I/E)
			{
				// VFTOI só no modo completo: a saída inteira relida como float vira NaN no host.
				int vfw;
				u32 w;
				do
					w = GenUpper(r, &vfw);
				while (!std::getenv("VU_HARNESS_HAZARDS") && (w & 0x3C) == 0x3C && ((w >> 6) & 31) == 5);
				return (w & 0x01FFFFFFu) | 0x4A000000u;
			}
			case 6: // VIADD VISUB VIAND VIOR
			{
				static const u32 ops[] = {0x30, 0x31, 0x34, 0x35};
				return Macro(F(RandVi(r), 16) | F(RandVi(r), 11) | F(RandViDst(r), 6) | ops[r.below(4)]);
			}
			case 7: // VIADDI
				return Macro(F(RandViDst(r), 16) | F(RandVi(r), 11) | (r.below(32) << 6) | 0x32);
			case 8: // VMOVE VMR32 VMTIR VMFIR
				switch (r.below(4))
				{
					case 0: return Macro(LowerT3(0, 12) | Dest(r) | F(RandVfDst(r), 16) | F(RandVf(r), 11));
					case 1: return Macro(LowerT3(1, 12) | Dest(r) | F(RandVfDst(r), 16) | F(RandVf(r), 11));
					case 2: return Macro(LowerT3(0, 15) | (r.below(4) << 21) | F(RandViDst(r), 16) | F(RandVf(r), 11));
					default: // VMFIR só no modo completo (inteiro com sinal estendido = NaN como float)
						if (!std::getenv("VU_HARNESS_HAZARDS"))
							return Macro(LowerT3(0, 12) | Dest(r) | F(RandVfDst(r), 16) | F(RandVf(r), 11));
						return Macro(LowerT3(1, 15) | Dest(r) | F(RandVfDst(r), 16) | F(RandVi(r), 11));
				}
			case 9: // VLQI VSQI VLQD VSQD VILWR VISWR
				switch (r.below(6))
				{
					case 0: return Macro(LowerT3(0, 13) | Dest(r) | F(RandVfDst(r), 16) | F(RandViDst(r), 11));
					case 1: return Macro(LowerT3(1, 13) | Dest(r) | F(RandViDst(r), 16) | F(RandVf(r), 11));
					case 2: return Macro(LowerT3(2, 13) | Dest(r) | F(RandVfDst(r), 16) | F(RandViDst(r), 11));
					case 3: return Macro(LowerT3(3, 13) | Dest(r) | F(RandViDst(r), 16) | F(RandVf(r), 11));
					case 4: return Macro(LowerT3(2, 15) | (1u << (21 + r.below(4))) | F(RandViDst(r), 16) | F(RandVi(r), 11));
					default: return Macro(LowerT3(3, 15) | (1u << (21 + r.below(4))) | F(RandVi(r), 16) | F(RandVi(r), 11));
				}
			case 10: // VDIV VSQRT VRSQRT VWAITQ
				switch (r.below(4))
				{
					case 0: return Macro(LowerT3(0, 14) | (r.below(4) << 23) | (r.below(4) << 21) | F(RandVf(r), 16) | F(RandVf(r), 11));
					case 1: return Macro(LowerT3(1, 14) | (r.below(4) << 23) | F(RandVf(r), 16));
					case 2: return Macro(LowerT3(2, 14) | (r.below(4) << 23) | (r.below(4) << 21) | F(RandVf(r), 16) | F(RandVf(r), 11));
					default: return Macro(LowerT3(3, 14));
				}
			case 11: // VRNEXT VRGET VRINIT VRXOR
				switch (r.below(4))
				{
					case 0: return Macro(LowerT3(2, 16) | (r.below(4) << 21) | F(RandVf(r), 11));
					case 1: return Macro(LowerT3(1, 16) | Dest(r) | F(RandVfDst(r), 16));
					case 2: return Macro(LowerT3(0, 16) | Dest(r) | F(RandVfDst(r), 16));
					default: return Macro(LowerT3(3, 16) | (r.below(4) << 21) | F(RandVf(r), 11));
				}
			case 12: // QMTC2 / QMFC2 (bit 0 = interlock)
				return (r.chance(50) ? 0x48A00000u : 0x48200000u) | (EeGpr(r) << 16) | (RandVf(r) << 11) | r.below(2);
			case 13: // CFC2 (os flags 16-18 só no modo completo: o modelo de flags do macro difere)
			{
				u32 fs;
				do
					fs = r.below(32);
				while (!std::getenv("VU_HARNESS_HAZARDS") && fs >= 16 && fs <= 18);
				return 0x48400000u | (EeGpr(r) << 16) | (fs << 11) | r.below(2);
			}
			case 14: // CTC2 (sem CMSAR1/FBRST/TPC/VPU_STAT, que disparam ou resetam VUs)
			{
				// VI1-15 só no modo completo: o interpretador do upstream grava 32 bits num VI de 16.
				// No modo padrão só R, I e Q: em VI1-15 (16 bits), CLIP (24) e CMSAR0 (16) o interpretador
				// do upstream grava 32 bits, e o JIT a largura real (como o interpretador do ARMSX2).
				static const u32 regs[] = {20, 21, 22, 16, 18, 27, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15};
				const u32 n = std::getenv("VU_HARNESS_HAZARDS") ? std::size(regs) : 3;
				return 0x48C00000u | (EeGpr(r) << 16) | (regs[r.below(n)] << 11) | r.below(2);
			}
			case 15: case 16: // LQC2 / SQC2
				return (r.chance(50) ? 0xD8000000u : 0xF8000000u) | (kEeBaseReg << 21) | (RandVf(r) << 16) | (r.below(kEeDataSize / 16) * 16);
			default: // ADDU / DADDU / OR / XOR entre GPRs
			{
				static const u32 fn[] = {0x21, 0x2D, 0x25, 0x26};
				return (EeGpr(r) << 21) | (EeGpr(r) << 16) | (EeGpr(r) << 11) | fn[r.below(4)];
			}
		}
	}

	// ------------------------------------------------------------------ modo "fpu" (COP1 do EE)
	// Programas com a FPU do EE (COP1): aritmética e ACC, DIV/SQRT/RSQRT, MAX/MIN, comparações com
	// BC1 logo depois, MFC1/MTC1/CFC1/CTC1, CVT.S/CVT.W e LWC1/SWC1. Rodam no JIT do EE (iFPU do
	// ARMSX2) e no interpretador do upstream.
	// No modo padrão o f31 é o destino exclusivo do CVT.W (um inteiro): nenhuma operação de float o
	// lê, e os bits só aparecem na comparação final. Ler um inteiro como float, como fazer ADDU/OR de
	// bits de float, gera NaN e expoente 255, em que o JIT segue o console (expoente 255 é um número
	// comum) e o interpretador do upstream não. Isso fica para o modo completo (VU_HARNESS_HAZARDS).
	bool FpuFull() { return std::getenv("VU_HARNESS_HAZARDS") != nullptr; }
	u32 Fr(Rng& r) { return FpuFull() ? r.below(32) : r.below(31); }
	u32 FrDst(Rng& r) { return r.below(31); }
	u32 CopS(u32 funct, u32 fd, u32 fs, u32 ft) { return 0x46000000u | (ft << 16) | (fs << 11) | (fd << 6) | funct; }

	// Uma instrução sem desvio (pode ir num delay slot); `extra` recebe a instrução que a completa.
	u32 GenFpuPlain(Rng& r, std::vector<u32>& extra)
	{
		const bool full = FpuFull();
		switch (r.below(full ? 24 : 19))
		{
			case 0: case 1: case 2: case 3: // ADD SUB MUL
			{
				static const u32 fn[] = {0x00, 0x01, 0x02};
				return CopS(fn[r.below(3)], FrDst(r), Fr(r), Fr(r));
			}
			case 4: case 5: // ADDA SUBA MULA MADD MSUB MADDA MSUBA
			{
				static const u32 fn[] = {0x18, 0x19, 0x1A, 0x1C, 0x1D, 0x1E, 0x1F};
				return CopS(fn[r.below(7)], FrDst(r), Fr(r), Fr(r));
			}
			case 6: // DIV
				return CopS(0x03, FrDst(r), Fr(r), Fr(r));
			case 7: // SQRT (fs não usado) / RSQRT
				return r.chance(50) ? CopS(0x04, FrDst(r), 0, Fr(r)) : CopS(0x16, FrDst(r), Fr(r), Fr(r));
			case 8: // ABS MOV NEG
			{
				static const u32 fn[] = {0x05, 0x06, 0x07};
				return CopS(fn[r.below(3)], FrDst(r), Fr(r), 0);
			}
			case 9: // MAX MIN
				return CopS(r.chance(50) ? 0x28 : 0x29, FrDst(r), Fr(r), Fr(r));
			case 10: // C.F C.EQ C.LT C.LE
			{
				static const u32 fn[] = {0x30, 0x32, 0x34, 0x36};
				return CopS(fn[r.below(4)], 0, Fr(r), Fr(r));
			}
			case 11: // CVT.W
				return CopS(0x24, full ? r.below(32) : 31, Fr(r), 0);
			case 12: // CVT.S (lê qualquer FPR, inclusive o inteiro do CVT.W)
				return 0x46800000u | (r.below(32) << 11) | (FrDst(r) << 6) | 0x20;
			case 13: case 14: // MTC1 / MFC1
				if (r.chance(50))
					return 0x44800000u | (EeGpr(r) << 16) | (FrDst(r) << 11);
				return 0x44000000u | (EeGpr(r) << 16) | (Fr(r) << 11);
			case 15: // CFC1 (FCR0 ou FCR31)
			{
				const u32 rt = EeGpr(r);
				const bool fcr31 = r.chance(70);
				// Só o bit C no modo padrão: os flags O/U/D/I seguem modelos diferentes (o DIV do JIT,
				// como o do x86 e o console, limpa I/D antes de dividir; o interpretador do upstream não).
				if (fcr31 && !full)
				{
					extra.push_back((rt << 16) | (rt << 11) | (23u << 6) | 0x02); // srl rt, rt, 23
					extra.push_back(0x30000000u | (rt << 21) | (rt << 16) | 1);  // andi rt, rt, 1
				}
				return 0x44400000u | (rt << 16) | ((fcr31 ? 31u : 0u) << 11);
			}
			case 16: // CTC1 FCR31 (no modo padrão de um GPR que só tem o bit C ou nada)
				return 0x44C00000u | (EeGpr(r) << 16) | (31u << 11);
			case 17: case 18: // LWC1 / SWC1
				if (r.chance(50))
					return 0xC4000000u | (kEeBaseReg << 21) | (FrDst(r) << 16) | (r.below(kEeDataSize / 4) * 4);
				return 0xE4000000u | (kEeBaseReg << 21) | (Fr(r) << 16) | (r.below(kEeDataSize / 4) * 4);
			default: // ADDU / OR entre GPRs (só no modo completo)
			{
				static const u32 fn[] = {0x21, 0x25};
				return (EeGpr(r) << 21) | (EeGpr(r) << 16) | (EeGpr(r) << 11) | fn[r.below(2)];
			}
		}
	}

	// Programa do modo fpu: às vezes uma comparação seguida de BC1F/BC1T/BC1FL/BC1TL para frente.
	std::vector<u32> GenFpuProgram(Rng& r)
	{
		std::vector<u32> prog;
		std::vector<u32> extra;
		const u32 len = 4 + r.below(40);
		auto plain = [&](bool delaySlot) {
			extra.clear();
			u32 w;
			do
			{
				extra.clear();
				w = GenFpuPlain(r, extra);
			} while (delaySlot && !extra.empty()); // o delay slot é uma instrução só
			prog.push_back(w);
			prog.insert(prog.end(), extra.begin(), extra.end());
			return 1 + extra.size();
		};
		while (prog.size() < len)
		{
			if (r.chance(10) && prog.size() + 6 < len)
			{
				static const u32 fn[] = {0x30, 0x32, 0x34, 0x36};
				prog.push_back(CopS(fn[r.below(4)], 0, Fr(r), Fr(r)));
				const size_t br = prog.size();
				prog.push_back(0x45000000u | (r.below(4) << 16));
				plain(true); // delay slot
				const u32 skip = 1 + r.below(3);
				for (u32 i = 0; i < skip; i++)
					plain(false);
				// Destino: logo depois das instruções puladas (offset relativo ao delay slot).
				prog[br] |= static_cast<u32>(prog.size() - (br + 1));
			}
			else
				plain(false);
		}
		return prog;
	}

	struct EeSnap
	{
		cpuRegisters cpu;
		fpuRegisters fpu;
		Snapshot vu;
		std::unique_ptr<u8[]> data{new u8[kEeDataSize]};
	};

	void EeSave(EeSnap& s)
	{
		std::memcpy(static_cast<void*>(&s.cpu), &cpuRegs, sizeof(cpuRegs));
		std::memcpy(static_cast<void*>(&s.fpu), &fpuRegs, sizeof(fpuRegs));
		Save(s.vu);
		std::memcpy(s.data.get(), eeMem->Main + kEeDataAddr, kEeDataSize);
	}

	void EeRestore(const EeSnap& s)
	{
		std::memcpy(static_cast<void*>(&cpuRegs), &s.cpu, sizeof(cpuRegs));
		std::memcpy(static_cast<void*>(&fpuRegs), &s.fpu, sizeof(fpuRegs));
		Restore(s.vu);
		std::memcpy(eeMem->Main + kEeDataAddr, s.data.get(), kEeDataSize);
	}

	void EeSetupEnv()
	{
		// VU_HARNESS_FPU_CLAMP=0..3: modo de clamp da FPU do EE (padrão do PCSX2: 1, "Normal"). No 1 o
		// JIT, como o x86, só grampeia resultados; o interpretador sempre grampeia as entradas (como o
		// modo 2, "Extra"). Operandos com expoente 255 só batem no modo 2.
		if (const char* c = std::getenv("VU_HARNESS_FPU_CLAMP"))
			EmuConfig.Cpu.Recompiler.SetEEClampMode(std::atoi(c));
		// Ambiente do EE, como o RecompilerTestEnvironment do ARMSX2.
		intCpu.Reserve();
		recCpu.Reserve();
		SysMemory::Reset();
		recCpu.Reset();
		intCpu.Reset();
		CpuMicroVU0.Reset();
		CpuMicroVU1.Reset();
		psxCpu = &psxInt;
		Cpu = &intCpu;
		CpuVU0 = &CpuIntVU0;
		CpuVU1 = &CpuIntVU1;
		EmuConfig.Speedhacks.vu1Instant = false;
		EmuConfig.Speedhacks.vuFlagHack = false; // o JIT pularia flags que o interpretador calcula
		psxRcntInit();
		psxNextDeltaCounter = 0x7FFFFFFF;
		psxNextStartCounter = 0;
		nextDeltaCounter = 0x7FFFFFFF;
		nextStartCounter = 0;
		memWrite32(kEeParkPc, 0x08000000u | ((kEeParkPc >> 2) & 0x03FFFFFFu)); // j park
		memWrite32(kEeParkPc + 4, 0);
	}

	// ------------------------------------------------------------------ modo "fpuops"
	// Uma instrução da FPU por vez, para cada par de operandos especiais: tabela do que o JIT e o
	// interpretador fazem de diferente, por operação e por classe de operando.
	struct FpuOpOut
	{
		u32 d, acc, fcr;
	};

	FpuOpOut RunOneFpu(bool jit, u32 code, u32 a, u32 b, u32 acc)
	{
		std::memset(&fpuRegs, 0, sizeof(fpuRegs));
		fpuRegs.fpr[1].UL = a;
		fpuRegs.fpr[2].UL = b;
		fpuRegs.fpr[3].UL = 0x3F800000u;
		fpuRegs.ACC.UL = acc;
		cpuRegs.CP0.n.Status.val = 0x70000000;
		cpuRegs.pc = kEeProgramPc;
		cpuRegs.branch = 0;
		cpuRegs.nextEventCycle = cpuRegs.cycle + 0x7FFFFFFF;
		const FPControlRegisterBackup fpcr(EmuConfig.Cpu.FPUFPCR);
		if (jit)
		{
			Cpu = &recCpu;
			recEeExecuteBlock(100000, kEeParkPc);
			Cpu = &intCpu;
		}
		else
		{
			for (int steps = 0; cpuRegs.pc != kEeParkPc && steps < 100; steps++)
				intCpu.Step();
		}
		return {fpuRegs.fpr[3].UL, fpuRegs.ACC.UL, fpuRegs.fcr31};
	}

	int RunFpuOpsCheck()
	{
		EeSetupEnv();
		std::printf("modo de clamp da FPU do EE: %d\n", EmuConfig.Cpu.Recompiler.GetEEClampMode());
		struct Op { const char* name; u32 funct; bool fs, ft, acc; };
		static const Op ops[] = {
			{"ADD", 0x00, true, true, false}, {"SUB", 0x01, true, true, false}, {"MUL", 0x02, true, true, false},
			{"DIV", 0x03, true, true, false}, {"SQRT", 0x04, false, true, false}, {"ABS", 0x05, true, false, false},
			{"NEG", 0x07, true, false, false}, {"RSQRT", 0x16, true, true, false}, {"ADDA", 0x18, true, true, false},
			{"SUBA", 0x19, true, true, false}, {"MULA", 0x1A, true, true, false}, {"MADD", 0x1C, true, true, true},
			{"MSUB", 0x1D, true, true, true}, {"MADDA", 0x1E, true, true, true}, {"MSUBA", 0x1F, true, true, true},
			{"CVT.W", 0x24, true, false, false}, {"MAX", 0x28, true, true, false}, {"MIN", 0x29, true, true, false},
			{"C.EQ", 0x32, true, true, false}, {"C.LT", 0x34, true, true, false}, {"C.LE", 0x36, true, true, false},
		};
		struct Val { const char* cls; u32 bits; };
		static const Val vals[] = {
			{"+0", 0x00000000}, {"-0", 0x80000000}, {"+den", 0x00400001}, {"-den", 0x80000123},
			{"1", 0x3F800000}, {"-1.5", 0xBFC00000}, {"2^-126", 0x00800000}, {"3", 0x40400000},
			{"+max", 0x7F7FFFFF}, {"-max", 0xFF7FFFFF}, {"big", 0x7E000001}, {"+inf", 0x7F800000},
			{"-inf", 0xFF800000}, {"+e255", 0x7FC00000}, {"-e255", 0xFFA00001}, {"e255max", 0x7FFFFFFF},
		};
		const char* only = std::getenv("VU_HARNESS_OP");
		int bad = 0;
		for (const Op& op : ops)
		{
			if (only && std::strcmp(only, op.name) != 0)
				continue;
			const u32 code = 0x46000000u | (2u << 16) | (1u << 11) | (3u << 6) | op.funct;
			memWrite32(kEeProgramPc, code);
			memWrite32(kEeProgramPc + 4, 0x08000000u | ((kEeParkPc >> 2) & 0x03FFFFFFu));
			memWrite32(kEeProgramPc + 8, 0);
			recCpu.Clear(kEeProgramPc, 3);
			int opBad = 0;
			for (const Val& va : vals)
				for (const Val& vb : vals)
					for (const Val& vc : vals)
					{
						if ((!op.ft && &vb != &vals[0]) || (!op.fs && &va != &vals[0]) || (!op.acc && &vc != &vals[4]))
							continue;
						// O ACC só recebe resultados grampeados (nos dois motores): expoente 255 é inalcançável.
						if (op.acc && (vc.bits & 0x7F800000u) == 0x7F800000u)
							continue;
						const FpuOpOut i = RunOneFpu(false, code, va.bits, vb.bits, vc.bits);
						const FpuOpOut j = RunOneFpu(true, code, va.bits, vb.bits, vc.bits);
						if (i.d == j.d && i.acc == j.acc && i.fcr == j.fcr)
							continue;
						opBad++;
						if (opBad <= 400)
							std::printf("%-6s s=%-7s t=%-7s acc=%-7s | int d=%08x acc=%08x fcr=%08x | rec d=%08x acc=%08x fcr=%08x\n",
								op.name, op.fs ? va.cls : "-", op.ft ? vb.cls : "-", op.acc ? vc.cls : "-",
								i.d, i.acc, i.fcr, j.d, j.acc, j.fcr);
					}
			std::printf("OP %-6s diferenças=%d\n", op.name, opBad);
			bad += opBad;
		}
		std::printf("RESUMO modo=fpuops: %d casos diferentes\n", bad);
		return bad ? 1 : 0;
	}

	int RunCop2Check(u32 count, u64 seed, u32 ulpTol, bool fpuMode = false)
	{
		EeSetupEnv();
		Rng r(seed);
		EeSnap start, jit, interp;
		u32 hard = 0, soft = 0, flags = 0, hangs = 0, maxUlp = 0;
		u32 fcrOnlyInt[32] = {}, fcrOnlyRec[32] = {}; // bits do FCR31 ligados só num dos lados
		const char* onlyEnv = std::getenv("VU_HARNESS_ONLY");
		const long only = onlyEnv ? std::strtol(onlyEnv, nullptr, 0) : -1;
		for (u32 n = 0; n < count; n++)
		{
			std::vector<u32> prog = fpuMode ? GenFpuProgram(r) : std::vector<u32>(4 + r.below(40));
			const bool full = std::getenv("VU_HARNESS_HAZARDS") != nullptr;
			for (size_t i = 0; !fpuMode && i < prog.size(); i++)
			{
				prog[i] = GenCop2Instr(r);
				// Q lido logo depois de DIV/SQRT/RSQRT depende do modelo de latência de cada motor:
				// no modo padrão a divisão vem seguida de VWAITQ.
				const u32 w = prog[i];
				if (!full && (w >> 25) == 0x25 && (w & 0x3C) == 0x3C && ((w >> 6) & 31) == 14 && (w & 3) != 3 && i + 1 < prog.size())
					prog[++i] = Macro(LowerT3(3, 14));
			}
			prog.push_back(0x08000000u | ((kEeParkPc >> 2) & 0x03FFFFFFu)); // j park
			prog.push_back(0);

			// Estado inicial: GPRs, VU0 e área de dados aleatórios.
			for (int i = 0; i < 32; i++)
				for (int j = 0; j < 4; j++)
					cpuRegs.GPR.r[i].UL[j] = (r.chance(50) || !std::getenv("VU_HARNESS_HAZARDS")) ? RandomFloat(r) : r.next();
			cpuRegs.GPR.r[0].UD[0] = cpuRegs.GPR.r[0].UD[1] = 0;
			cpuRegs.GPR.r[kEeBaseReg].UD[0] = kEeDataAddr;
			cpuRegs.GPR.r[kEeBaseReg].UD[1] = 0;
			cpuRegs.CP0.n.Status.val = 0x70000000; // CU0..CU2, modo kernel, sem interrupções
			cpuRegs.pc = kEeProgramPc;
			cpuRegs.branch = 0;
			cpuRegs.nextEventCycle = cpuRegs.cycle + 0x7FFFFFFF;
			RandomState(r);
			VUX.VI[REG_VPU_STAT].UL = 0;
			if (fpuMode) // só aqui: no cop2 a sequência aleatória continua a de antes
			{
				for (int i = 0; i < 32; i++)
					fpuRegs.fpr[i].UL = (r.chance(90) || !full) ? RandomFloat(r) : r.next();
				fpuRegs.ACC.UL = RandomFloat(r);
				fpuRegs.ACCflag = 0;
				fpuRegs.fcr31 = r.chance(50) ? 0x00800000u : 0u; // só o bit C; os flags começam limpos
			}
			for (u32 i = 0; i < kEeDataSize / 4; i++)
			{
				const u32 v = (r.chance(50) || !std::getenv("VU_HARNESS_HAZARDS")) ? RandomFloat(r) : r.next();
				std::memcpy(eeMem->Main + kEeDataAddr + i * 4, &v, 4);
			}
			if (only >= 0 && static_cast<long>(n) != only)
				continue;

			for (size_t i = 0; i < prog.size(); i++)
				memWrite32(kEeProgramPc + static_cast<u32>(i * 4), prog[i]);
			recCpu.Clear(kEeProgramPc, static_cast<u32>(prog.size()));
			EeSave(start);

			// As duas pernas rodam com o FPCR do EE de produção (VMManager aplica FPUFPCR na thread
			// da CPU): sem ele o flush-to-zero do host fica desligado e denormais passam pelo JIT.
			const FPControlRegisterBackup fpcr(EmuConfig.Cpu.FPUFPCR);

			// JIT do EE (+ iCOP2), com o VU0 do microVU como em produção.
			Cpu = &recCpu;
			CpuVU0 = &CpuMicroVU0;
			recEeExecuteBlock(100000, kEeParkPc);
			Cpu = &intCpu;
			CpuVU0 = &CpuIntVU0;
			const bool jitParked = cpuRegs.pc == kEeParkPc;
			EeSave(jit);

			// Interpretador do EE, instrução por instrução, até o park.
			EeRestore(start);
			int steps = 0;
			while (cpuRegs.pc != kEeParkPc && steps < 20000)
			{
				intCpu.Step();
				steps++;
			}
			const bool intParked = cpuRegs.pc == kEeParkPc;
			EeSave(interp);
			EeRestore(start);

			g_listAll = only >= 0;
			Diff d = Compare(interp.vu, jit.vu, ulpTol);
			for (int i = 0; i < 32; i++)
				for (int j = 0; j < 4; j++)
				{
					const u32 a = interp.cpu.GPR.r[i].UL[j], b = jit.cpu.GPR.r[i].UL[j];
					const u32 u = UlpDiff(a, b);
					if (u == 0)
						continue;
					d.maxUlp = std::max(d.maxUlp, u);
					if (u <= ulpTol)
						d.soft++;
					else
					{
						d.hard++;
						Note(d, "GPR", i * 4 + j, a, b);
					}
				}
			for (int i = 0; i < 33; i++)
			{
				const u32 a = i < 32 ? interp.fpu.fpr[i].UL : interp.fpu.ACC.UL;
				const u32 b = i < 32 ? jit.fpu.fpr[i].UL : jit.fpu.ACC.UL;
				const u32 u = UlpDiff(a, b);
				if (u == 0)
					continue;
				d.maxUlp = std::max(d.maxUlp, u);
				if (u <= ulpTol)
					d.soft++;
				else
				{
					d.hard++;
					Note(d, i < 32 ? "FPR" : "ACC", i, a, b);
				}
			}
			if (interp.fpu.fcr31 != jit.fpu.fcr31)
			{
				// Bit C é resultado de comparação: tem de bater. Os flags O/U/D/I (e os "sticky")
				// só informam, como os flags do VU.
				if ((interp.fpu.fcr31 ^ jit.fpu.fcr31) & 0x00800000u)
				{
					d.hard++;
					Note(d, "FCR31", 31, interp.fpu.fcr31, jit.fpu.fcr31);
				}
				else
				{
					d.flags++;
					for (int b = 0; b < 32; b++)
						if (((interp.fpu.fcr31 ^ jit.fpu.fcr31) >> b) & 1)
						{
							if ((interp.fpu.fcr31 >> b) & 1)
								fcrOnlyInt[b]++;
							else
								fcrOnlyRec[b]++;
						}
					if (g_listAll)
						std::printf("    FCR31 int=%08x rec=%08x (só flags)\n", interp.fpu.fcr31, jit.fpu.fcr31);
				}
			}
			for (u32 i = 0; i < kEeDataSize / 4; i++)
			{
				u32 a, b;
				std::memcpy(&a, interp.data.get() + i * 4, 4);
				std::memcpy(&b, jit.data.get() + i * 4, 4);
				const u32 u = UlpDiff(a, b);
				if (u > ulpTol)
				{
					d.hard++;
					Note(d, "DATA", static_cast<int>(i * 4), a, b);
				}
				else if (u)
					d.soft++;
			}
			if (!jitParked || !intParked)
			{
				hangs++;
				d.hard++;
				if (d.where.empty())
					d.where = jitParked ? "interpretador não chegou ao fim" : "JIT não chegou ao fim";
			}
			if (d.flags && !d.hard && std::getenv("VU_HARNESS_LISTFLAGS"))
			{
				std::printf("FLAGS prog %u (%zu instr)\n  ", n, prog.size());
				for (u32 w : prog)
					std::printf("%08x ", w);
				std::printf("\n");
			}
			maxUlp = std::max(maxUlp, d.maxUlp);
			if (d.soft) soft++;
			if (d.flags) flags++;
			if (d.hard)
			{
				hard++;
				if (hard <= 20 || only >= 0)
				{
					std::printf("DIVERGE prog %u (%zu instr): %u diferenças; primeira: %s; flags=%u\n  ", n, prog.size(), d.hard, d.where.c_str(), d.flags);
					for (u32 w : prog)
						std::printf("%08x ", w);
					std::printf("\n");
				}
			}
		}
		std::printf("RESUMO modo=%s programas=%u semente=%" PRIu64 " tolerancia=%u ULP: divergentes=%u, "
					"so-arredondamento=%u (max %u ULP), flags-diferentes=%u, sem chegar ao fim=%u\n",
			fpuMode ? "fpu" : "cop2", count, seed, ulpTol, hard, soft, maxUlp, flags, hangs);
		if (fpuMode)
		{
			static const char* const names[32] = {nullptr, nullptr, nullptr, "SU", "SO", "SD", "SI", nullptr, nullptr, nullptr,
				nullptr, nullptr, nullptr, nullptr, "U", "O", "D", "I", nullptr, nullptr, nullptr, nullptr, nullptr, "C"};
			for (int b = 0; b < 32; b++)
				if (fcrOnlyInt[b] || fcrOnlyRec[b])
					std::printf("  FCR31 bit %d (%s): só no interpretador=%u, só no JIT=%u\n", b, names[b] ? names[b] : "?", fcrOnlyInt[b], fcrOnlyRec[b]);
		}
		// Cadeias longas de FMAC acumulam diferenças de arredondamento além de qualquer tolerância em
		// ULP: VU_HARNESS_MAX_FAIL aceita até N programas divergentes.
		PrintFlagSummary();
		const char* maxFail = std::getenv("VU_HARNESS_MAX_FAIL");
		return hard > (maxFail ? std::strtoul(maxFail, nullptr, 0) : 0) ? 1 : 0;
	}
} // namespace

int main(int argc, char** argv)
{
	const std::string modeArg = argc > 1 ? argv[1] : "mix";
	const u32 count = argc > 2 ? static_cast<u32>(std::strtoul(argv[2], nullptr, 0)) : 500;
	const u64 seed = argc > 3 ? std::strtoull(argv[3], nullptr, 0) : 1;
	const u32 ulpTol = argc > 4 ? static_cast<u32>(std::strtoul(argv[4], nullptr, 0)) : 2;
	if (const char* v = std::getenv("VU_HARNESS_VU"); v && v[0] == '0')
	{
		g_vu = 0;
		g_memSize = VU0_MEMSIZE;
		g_progSize = VU0_PROGSIZE;
		g_runBit = 0x1;
	}
	Mode mode = Mode::Mix;
	if (modeArg == "self") mode = Mode::Self;
	else if (modeArg == "int") mode = Mode::Int;
	else if (modeArg == "float") mode = Mode::Float;

	Log::SetHostOutputLevel(std::getenv("VU_HARNESS_VERBOSE") ? LOGLEVEL_DEV : LOGLEVEL_WARNING, LogToStderr);

	// VU_HARNESS_VU_CLAMP=0..3: modo de clamp dos VUs (padrão do PCSX2: 1, "Normal"). Como na FPU, o
	// interpretador sempre grampeia as entradas; o JIT só nos modos mais altos.
	if (const char* c = std::getenv("VU_HARNESS_VU_CLAMP"))
	{
		const int m = std::atoi(c);
		auto& rc = EmuConfig.Cpu.Recompiler;
		rc.vu0Overflow = rc.vu1Overflow = m >= 1;
		rc.vu0ExtraOverflow = rc.vu1ExtraOverflow = m >= 2;
		rc.vu0SignOverflow = rc.vu1SignOverflow = m >= 3;
	}
	EmuConfig.Speedhacks.vuThread = false;
	// Speedhack "VU Flag Hack" (ligado por padrão): o JIT pula status/MAC que acha que ninguém lê.
	// VU_HARNESS_FLAGHACK=1 mantém o padrão de produção; sem ela o harness compara os flags inteiros.
	EmuConfig.Speedhacks.vuFlagHack = std::getenv("VU_HARNESS_FLAGHACK") != nullptr;
	EmuConfig.Cpu.Recompiler.EnableVU0 = true;
	EmuConfig.Cpu.Recompiler.EnableVU1 = true;

	if (!SysMemory::Allocate())
	{
		std::fprintf(stderr, "SysMemory::Allocate falhou\n");
		return 2;
	}
	vuMemReset();
	CpuIntVU0.Reset();
	CpuIntVU1.Reset();
	CpuMicroVU0.Reserve();
	CpuMicroVU1.Reserve();
	CpuMicroVU0.Reset();
	CpuMicroVU1.Reset();

	if (modeArg == "cop2" || modeArg == "fpu")
	{
		g_vu = 0;
		g_memSize = VU0_MEMSIZE;
		g_progSize = VU0_PROGSIZE;
		g_runBit = 0x1;
		const int rc = RunCop2Check(count, seed, ulpTol, modeArg == "fpu");
		std::fflush(stdout);
		std::_Exit(rc);
	}
	if (modeArg == "fpuops")
	{
		const int rc = RunFpuOpsCheck();
		std::fflush(stdout);
		std::_Exit(rc);
	}
	if (modeArg == "efu")
	{
		const int rc = RunEfuCheck(count, seed);
		std::fflush(stdout);
		std::_Exit(rc);
	}

	BaseVUmicroCPU& recCpu = (mode == Mode::Self) ? IntVU() : RecVU();
	const Mode genMode = (mode == Mode::Self) ? Mode::Mix : mode;

	Rng rng(seed);
	Snapshot start, a, b;
	u32 hardFail = 0, softProgs = 0, flagProgs = 0, maxUlp = 0, changedProgs = 0, unfinished = 0;
	const char* onlyEnv = std::getenv("VU_HARNESS_ONLY");
	const long only = onlyEnv ? std::strtol(onlyEnv, nullptr, 0) : -1;
	for (u32 n = 0; n < count; n++)
	{
		std::vector<Pair> prog = GenProgram(rng, genMode);
		if (const char* fixed = std::getenv("VU_HARNESS_PROG"))
		{
			// Programa fixo "upper:lower,upper:lower,..." (hex), estado aleatório.
			prog.clear();
			for (const char* c = fixed; *c;)
			{
				Pair pr;
				pr.upper = static_cast<u32>(std::strtoul(c, const_cast<char**>(&c), 16));
				if (*c == ':') c++;
				pr.lower = static_cast<u32>(std::strtoul(c, const_cast<char**>(&c), 16));
				prog.push_back(pr);
				if (*c == ',') c++;
			}
		}
		if (only >= 0 && static_cast<long>(n) != only)
		{
			RandomState(rng); // mantém a sequência aleatória igual à da rodada completa
			continue;
		}
		g_listAll = only >= 0;
		if (g_listAll)
		{
			std::printf("programa %u:\n", n);
			for (size_t i = 0; i < prog.size(); i++)
				std::printf("  %02zu: upper %08x lower %08x\n", i, prog[i].upper, prog[i].lower);
		}
		std::memset(VUX.Micro, 0, g_progSize);
		for (size_t i = 0; i < prog.size(); i++)
		{
			std::memcpy(VUX.Micro + i * 8, &prog[i].lower, 4);
			std::memcpy(VUX.Micro + i * 8 + 4, &prog[i].upper, 4);
		}
		RecVU().Clear(0, g_progSize);

		RandomState(rng);
		Save(start);
		if (g_listAll && std::getenv("VU_HARNESS_TRACE"))
		{
			Restore(start);
			VUX.VI[REG_TPC].UL = 0;
			VPU_STAT_REG |= g_runBit;
			std::printf("  rastreio do interpretador (par: VIs alterados):\n");
			for (int step = 0; step < 300 && (VPU_STAT_REG & g_runBit); step++)
			{
				u32 before[16];
				for (int i = 0; i < 16; i++) before[i] = VUX.VI[i].UL;
				const u32 pc = VUX.VI[REG_TPC].UL;
				IntVU().Step();
				std::printf("    %02u:", pc / 8);
				for (int i = 0; i < 16; i++)
					if (VUX.VI[i].UL != before[i])
						std::printf(" VI%d=%04x", i, VUX.VI[i].UL & 0xFFFF);
				std::printf("\n");
			}
		}
		Run(IntVU(), start, a);
		Run(recCpu, start, b);

		const Diff d = Compare(a, b, ulpTol);
		{
			// O programa tem de ter feito algo: o estado final do JIT difere do inicial.
			const bool list = g_listAll;
			g_listAll = false;
			g_flagStats = false;
			const Diff moved = Compare(start, b, 0);
			g_flagStats = true;
			g_listAll = list;
			if (moved.hard + moved.flags > 0)
				changedProgs++;
			if (b.regs.VI[REG_TPC].UL == 0 || (VPU_STAT_REG & g_runBit))
				unfinished++;
		}
		if (d.flags && !d.hard && std::getenv("VU_HARNESS_LISTFLAGS"))
		{
			std::printf("FLAGS prog %u (%zu pares)\n  ", n, prog.size());
			for (const Pair& p : prog)
				std::printf("%08x:%08x ", p.upper, p.lower);
			std::printf("\n");
		}
		maxUlp = std::max(maxUlp, d.maxUlp);
		if (d.soft) softProgs++;
		if (d.flags) flagProgs++;
		if (d.hard)
		{
			hardFail++;
			if (hardFail <= 20)
			{
				std::printf("DIVERGE prog %u (%zu pares): %u diferenças; primeira: %s; flags=%u\n  ", n, prog.size(), d.hard, d.where.c_str(), d.flags);
				for (const Pair& p : prog)
					std::printf("%08x:%08x ", p.upper, p.lower);
				std::printf("\n");
			}
		}
	}

	std::printf("RESUMO VU%d modo=%s programas=%u semente=%" PRIu64 " tolerancia=%u ULP: divergentes=%u, "
				"so-arredondamento=%u (max %u ULP), flags-diferentes=%u; programas que mudaram o estado=%u, "
				"sem terminar (sem E-bit)=%u\n",
		g_vu, modeArg.c_str(), count, seed, ulpTol, hardFail, softProgs, maxUlp, flagProgs, changedProgs, unfinished);
	PrintFlagSummary();
	std::fflush(stdout);
	// Sem desligar o microVU nem a thread do MTVU: o processo termina aqui.
	std::_Exit(hardFail ? 1 : 0);
}
