// Testes do core portátil, rodando no PC (sem Android/NDK). Leves: usam imagens sintéticas.
//   ./tests/host/run.sh
#include <fcntl.h>
#include <unistd.h>
#include <zlib.h>

#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <thread>
#include <vector>

#include "core/bios.h"
#include "core/common.h"
#include "core/disc.h"
#include "core/display.h"
#include "core/emu_core.h"
#include "core/emulator.h"
#include "core/memcard.h"
#include "core/savestate.h"

using namespace ember;

static int g_failures = 0;
static int g_checks = 0;
#define CHECK(cond)                                                        \
  do {                                                                     \
    ++g_checks;                                                            \
    if (!(cond)) {                                                         \
      ++g_failures;                                                        \
      std::fprintf(stderr, "FALHOU %s:%d: %s\n", __FILE__, __LINE__, #cond); \
    }                                                                      \
  } while (0)

static std::string TmpPath(const char* name) {
  const char* dir = std::getenv("TEST_TMPDIR");
  return std::string(dir ? dir : "/tmp") + "/" + name;
}

static void WriteFile(const std::string& path, const std::vector<uint8_t>& data) {
  FILE* f = std::fopen(path.c_str(), "wb");
  std::fwrite(data.data(), 1, data.size(), f);
  std::fclose(f);
}

// ------------------------------------------------------------------------------------------
static void TestDisplay() {
  Rect r = ComputeViewport(2400, 1080, AspectMode::Ratio4_3, 0, false, 448);
  CHECK(r.h == 1080 && r.w == 1440 && r.x == 480 && r.y == 0);
  r = ComputeViewport(2400, 1080, AspectMode::Ratio16_9, 0, false, 448);
  CHECK(r.w == 1920 && r.h == 1080 && r.x == 240);
  r = ComputeViewport(2400, 1080, AspectMode::Stretch, 0, false, 448);
  CHECK(r.w == 2400 && r.h == 1080 && r.x == 0);
  r = ComputeViewport(2400, 1080, AspectMode::Auto, 16.0f / 9.0f, false, 448);
  CHECK(r.w == 1920);
  r = ComputeViewport(2400, 1080, AspectMode::Ratio4_3, 0, true, 448);
  CHECK(r.h == 896 && r.w == 1195 && r.y == 92);
  r = ComputeViewport(1000, 1000, AspectMode::Ratio16_9, 0, false, 448);  // tela "retrato": letterbox
  CHECK(r.w == 1000 && r.h == 563 && r.y == 218);
  CHECK(AspectModeFromInt(99) == AspectMode::Auto);

  int w, h;
  ComputeInternalResolution(0.5f, 640, 448, w, h);
  CHECK(w == 320 && h == 224);
  ComputeInternalResolution(1.0f, 640, 448, w, h);
  CHECK(w == 640 && h == 448);
  ComputeInternalResolution(3.0f, 640, 448, w, h);
  CHECK(w == 1920 && h == 1344);
  ComputeInternalResolution(0.75f, 640, 512, w, h);
  CHECK(w == 480 && h == 384);
}

// ------------------------------------------------------------------------------------------
static void TestBios() {
  std::vector<uint8_t> rom(4u << 20, 0);
  const size_t romdir = 0x2700;
  struct E { const char* name; uint32_t size; } entries[] = {
      {"RESET", 0x2800}, {"ROMDIR", 0x50}, {"EXTINFO", 0x10}, {"ROMVER", 0x10}};
  for (size_t i = 0; i < 4; ++i) {
    uint8_t* e = rom.data() + romdir + i * 16;
    std::memcpy(e, entries[i].name, std::strlen(entries[i].name));
    WriteLE32(e + 12, entries[i].size);
  }
  std::memcpy(rom.data() + 0x2800 + 0x50 + 0x10, "0220EC20060905\n", 15);
  BiosInfo b = ParseBios(rom.data(), rom.size());
  CHECK(b.valid);
  CHECK(b.version == "2.20");
  CHECK(b.region == "Europa");
  CHECK(b.type == "Retail");
  CHECK(b.date == "2006-09-05");

  std::vector<uint8_t> junk(4u << 20, 0x5A);
  CHECK(!ParseBios(junk.data(), junk.size()).valid);
  CHECK(!ParseBios(rom.data(), 1000).valid);
}

// ------------------------------------------------------------------------------------------
static void PutDirRecord(uint8_t* p, uint32_t lba, uint32_t size, bool dir, const std::string& name) {
  const uint8_t len = uint8_t(33 + name.size() + (name.size() % 2 == 0 ? 1 : 0));
  std::memset(p, 0, len);
  p[0] = len;
  WriteLE32(p + 2, lba);
  WriteLE32(p + 10, size);
  p[25] = dir ? 2 : 0;
  p[32] = uint8_t(name.size());
  std::memcpy(p + 33, name.data(), name.size());
}

static std::vector<uint8_t> MakeIso() {
  std::vector<uint8_t> iso(2048 * 32, 0);
  uint8_t* pvd = iso.data() + 16 * 2048;
  pvd[0] = 1;
  std::memcpy(pvd + 1, "CD001", 5);
  PutDirRecord(pvd + 156, 20, 2048, true, std::string(1, '\0'));
  uint8_t* root = iso.data() + 20 * 2048;
  size_t pos = 0;
  PutDirRecord(root + pos, 20, 2048, true, std::string(1, '\0'));
  pos += root[pos];
  PutDirRecord(root + pos, 20, 2048, true, std::string(1, '\1'));
  pos += root[pos];
  const std::string cnf = "BOOT2 = cdrom0:\\SLUS_203.12;1\r\nVER = 1.00\r\nVMODE = NTSC\r\n";
  PutDirRecord(root + pos, 21, uint32_t(cnf.size()), false, "SYSTEM.CNF;1");
  std::memcpy(iso.data() + 21 * 2048, cnf.data(), cnf.size());
  return iso;
}

static std::vector<uint8_t> IsoToRaw(const std::vector<uint8_t>& iso) {
  const size_t n = iso.size() / 2048;
  std::vector<uint8_t> raw(n * 2352, 0);
  for (size_t s = 0; s < n; ++s) {
    uint8_t* d = raw.data() + s * 2352;
    d[0] = 0;
    std::memset(d + 1, 0xFF, 10);
    d[11] = 0;
    d[15] = 2;  // modo 2 form 1: dados em +24
    std::memcpy(d + 24, iso.data() + s * 2048, 2048);
  }
  return raw;
}

static std::vector<uint8_t> IsoToCso(const std::vector<uint8_t>& iso) {
  const uint32_t bs = 2048;
  const size_t blocks = iso.size() / bs;
  std::vector<uint8_t> out(24 + (blocks + 1) * 4, 0);
  std::memcpy(out.data(), "CISO", 4);
  WriteLE32(out.data() + 4, 24);
  WriteLE64(out.data() + 8, iso.size());
  WriteLE32(out.data() + 16, bs);
  out[20] = 1;
  out[21] = 0;
  for (size_t b = 0; b < blocks; ++b) {
    WriteLE32(out.data() + 24 + b * 4, uint32_t(out.size()) | (b == 16 ? 0x80000000u : 0));
    if (b == 16) {  // um bloco sem compressão para testar esse caminho
      out.insert(out.end(), iso.begin() + long(b * bs), iso.begin() + long((b + 1) * bs));
      continue;
    }
    z_stream zs{};
    deflateInit2(&zs, 9, Z_DEFLATED, -15, 8, Z_DEFAULT_STRATEGY);
    std::vector<uint8_t> comp(bs * 2);
    zs.next_in = const_cast<uint8_t*>(iso.data() + b * bs);
    zs.avail_in = bs;
    zs.next_out = comp.data();
    zs.avail_out = uInt(comp.size());
    deflate(&zs, Z_FINISH);
    comp.resize(zs.total_out);
    deflateEnd(&zs);
    out.insert(out.end(), comp.begin(), comp.end());
  }
  WriteLE32(out.data() + 24 + blocks * 4, uint32_t(out.size()));
  return out;
}

static DiscInfo ProbeFile(const std::string& path) {
  std::string err;
  auto disc = OpenDiscImage(::open(path.c_str(), O_RDONLY), path, &err);
  if (!disc) {
    DiscInfo d;
    d.error = err;
    return d;
  }
  return ProbeDisc(*disc);
}

static void TestDisc() {
  const auto iso = MakeIso();
  const std::string isoPath = TmpPath("t.iso"), binPath = TmpPath("t.bin"), csoPath = TmpPath("t.cso");
  WriteFile(isoPath, iso);
  WriteFile(binPath, IsoToRaw(iso));
  WriteFile(csoPath, IsoToCso(iso));

  for (const std::string& p : {isoPath, binPath, csoPath}) {
    DiscInfo d = ProbeFile(p);
    CHECK(d.ok);
    CHECK(d.serial == "SLUS-20312");
    CHECK(d.videoMode == "NTSC");
    CHECK(d.version == "1.00");
    if (!d.ok) std::fprintf(stderr, "  %s: %s\n", p.c_str(), d.error.c_str());
  }
  CHECK(std::string(ProbeFile(binPath).format) == "BIN");
  CHECK(std::string(ProbeFile(csoPath).format) == "CSO");
  CHECK(SerialFromBootPath("cdrom0:\\SCES_500.51;1") == "SCES-50051");
  CHECK(!ProbeFile(TmpPath("nao_existe.chd")).ok);

  std::vector<uint8_t> blank(2048 * 20, 0);
  WriteFile(TmpPath("blank.iso"), blank);
  CHECK(!ProbeFile(TmpPath("blank.iso")).ok);
}

// ------------------------------------------------------------------------------------------
struct CardBuilder {
  std::vector<uint8_t> img = std::vector<uint8_t>(size_t(MemoryCard::RawSizeForMegabytes(8)), 0xFF);
  uint8_t* Page(uint32_t p) { return img.data() + size_t(p) * MemoryCard::kRawPageSize; }
  void WriteCluster(uint32_t abs, const std::vector<uint8_t>& data) {
    std::vector<uint8_t> c(1024, 0xFF);
    std::memcpy(c.data(), data.data(), std::min<size_t>(1024, data.size()));
    std::memcpy(Page(abs * 2), c.data(), 512);
    std::memcpy(Page(abs * 2 + 1), c.data() + 512, 512);
  }
  static void DirEntry(uint8_t* e, uint16_t mode, uint32_t length, uint32_t cluster, const char* name) {
    std::memset(e, 0, 512);
    e[0] = uint8_t(mode);
    e[1] = uint8_t(mode >> 8);
    WriteLE32(e + 4, length);
    WriteLE32(e + 0x10, cluster);
    const uint8_t mod[8] = {0, 30, 45, 21, 28, 11, 0xEA, 0x07};  // 2026-11-28 21:45:30
    std::memcpy(e + 0x18, mod, 8);
    std::memcpy(e + 0x40, name, std::strlen(name));
  }
};

static void TestMemoryCard() {
  const std::string path = TmpPath("Mcd001.ps2");
  std::remove(path.c_str());
  std::string err;
  CHECK(MemoryCard::CreateBlank(path, 8, &err));
  {
    FILE* f = std::fopen(path.c_str(), "rb");
    std::fseek(f, 0, SEEK_END);
    CHECK(std::ftell(f) == 8650752);
    std::fclose(f);
  }
  McDirectory blank = ReadMemoryCardDirectory(path);
  CHECK(blank.ok && !blank.formatted && blank.error.empty() && blank.sizeMegabytes == 8);

  MemoryCard mc;
  CHECK(mc.Open(path, &err));
  CHECK(mc.PageCount() == 16384);
  uint8_t page[528], back[528];
  for (int i = 0; i < 528; ++i) page[i] = uint8_t(i * 7);
  CHECK(mc.WritePage(5, page));
  CHECK(mc.ReadPage(5, back) && std::memcmp(page, back, 528) == 0);
  CHECK(mc.EraseBlock(0));
  CHECK(mc.ReadPage(5, back) && back[0] == 0xFF && back[527] == 0xFF);
  CHECK(!mc.ReadPage(16384, back));
  mc.Close();

  // Cartão formatado sintético: 1 save com icon.sys.
  CardBuilder cb;
  uint8_t* sb = cb.Page(0);
  std::memcpy(sb, "Sony PS2 Memory Card Format 1.2.0.0", 35);
  sb[0x28] = 0x00; sb[0x29] = 0x02;  // page_len 512
  sb[0x2A] = 2; sb[0x2B] = 0;        // pages_per_cluster
  sb[0x2C] = 16; sb[0x2D] = 0;       // pages_per_block
  WriteLE32(sb + 0x30, 8192);        // clusters_per_card
  WriteLE32(sb + 0x34, 41);          // alloc_offset
  WriteLE32(sb + 0x38, 8135);        // alloc_end
  WriteLE32(sb + 0x3C, 0);           // rootdir_cluster
  WriteLE32(sb + 0x50, 8);           // ifc_list[0]
  for (int i = 1; i < 32; ++i) WriteLE32(sb + 0x50 + i * 4, 0xFFFFFFFFu);

  std::vector<uint8_t> indirect(1024, 0xFF);
  WriteLE32(indirect.data(), 9);
  cb.WriteCluster(8, indirect);
  std::vector<uint8_t> fat(1024);
  for (int i = 0; i < 256; ++i) WriteLE32(fat.data() + i * 4, 0x7FFFFFFFu);
  WriteLE32(fat.data() + 0 * 4, 0x80000001u);
  WriteLE32(fat.data() + 1 * 4, 0xFFFFFFFFu);
  WriteLE32(fat.data() + 2 * 4, 0x80000003u);
  WriteLE32(fat.data() + 3 * 4, 0xFFFFFFFFu);
  WriteLE32(fat.data() + 4 * 4, 0xFFFFFFFFu);
  cb.WriteCluster(9, fat);

  std::vector<uint8_t> rootDir(2048, 0);
  CardBuilder::DirEntry(rootDir.data(), 0x8427, 3, 0, ".");
  CardBuilder::DirEntry(rootDir.data() + 512, 0xA426, 0, 0, "..");
  CardBuilder::DirEntry(rootDir.data() + 1024, 0x8427, 3, 2, "BASLUS-20312SAVE");
  cb.WriteCluster(41 + 0, {rootDir.begin(), rootDir.begin() + 1024});
  cb.WriteCluster(41 + 1, {rootDir.begin() + 1024, rootDir.end()});

  std::vector<uint8_t> saveDir(2048, 0);
  CardBuilder::DirEntry(saveDir.data(), 0x8427, 3, 0, ".");
  CardBuilder::DirEntry(saveDir.data() + 512, 0xA426, 0, 0, "..");
  CardBuilder::DirEntry(saveDir.data() + 1024, 0x8497, 964, 4, "icon.sys");
  cb.WriteCluster(41 + 2, {saveDir.begin(), saveDir.begin() + 1024});
  cb.WriteCluster(41 + 3, {saveDir.begin() + 1024, saveDir.end()});

  std::vector<uint8_t> icon(964, 0);
  std::memcpy(icon.data(), "PS2D", 4);
  const uint16_t title[] = {0x8273, 0x8264, 0x8272, 0x8273, 0x8140, 0x8272, 0x8260, 0x8275, 0x8264};
  for (size_t i = 0; i < 9; ++i) {
    icon[0xC0 + i * 2] = uint8_t(title[i] >> 8);
    icon[0xC0 + i * 2 + 1] = uint8_t(title[i]);
  }
  cb.WriteCluster(41 + 4, icon);

  McDirectory d = ParseMemoryCardImage(cb.img);
  CHECK(d.ok && d.formatted);
  CHECK(d.saves.size() == 1);
  if (!d.saves.empty()) {
    CHECK(d.saves[0].directory == "BASLUS-20312SAVE");
    CHECK(d.saves[0].title == "TEST SAVE");
    CHECK(d.saves[0].sizeBytes == 3 * 1024);
    CHECK(d.saves[0].modified == "2026-11-28 21:45");
  }
  CHECK(d.freeBytes == 251u * 1024u);
  if (!d.error.empty()) std::fprintf(stderr, "  memcard: %s\n", d.error.c_str());
}

// ------------------------------------------------------------------------------------------
static void TestSaveState() {
  Frame f;
  f.width = 640;
  f.height = 448;
  f.pixels.assign(640 * 448, PackRGBA(10, 200, 30));
  const Thumbnail t = MakeThumbnail(f, 4.0f / 3.0f);
  CHECK(t.width == 192 && t.height == 144 && t.rgba[0] == PackRGBA(10, 200, 30));

  StateWriter w;
  const uint64_t a = 0x1122334455667788ull;
  std::vector<uint8_t> big(1 << 20);
  for (size_t i = 0; i < big.size(); ++i) big[i] = uint8_t(i * 31);
  w.AddPod(FourCC('A', 'A', 'A', 'A'), a);
  w.AddSection(FourCC('B', 'I', 'G', ' '), big.data(), big.size());
  StateMeta meta;
  meta.coreId = 42;
  meta.serial = "SLUS-20312";
  meta.timestamp = 1764366330;
  const std::string path = TmpPath("slot1.embst");
  std::string err;
  CHECK(w.WriteToFile(path, meta, t, &err));

  StateMeta m2;
  Thumbnail t2;
  CHECK(StateReader::ReadHeader(path, &m2, &t2));
  CHECK(m2.serial == "SLUS-20312" && m2.coreId == 42 && m2.timestamp == 1764366330);
  CHECK(t2.width == 192 && t2.rgba == t.rgba);

  StateReader r;
  CHECK(r.LoadFromFile(path, &err));
  uint64_t a2 = 0;
  CHECK(r.ReadPod(FourCC('A', 'A', 'A', 'A'), a2) && a2 == a);
  const uint8_t* d;
  size_t n;
  CHECK(r.GetSection(FourCC('B', 'I', 'G', ' '), &d, &n) && n == big.size() && std::memcmp(d, big.data(), n) == 0);
  CHECK(!r.GetSection(FourCC('N', 'O', 'P', 'E'), &d, &n));

  // Corrompe o payload: deve ser rejeitado, nunca carregado pela metade.
  FILE* fp = std::fopen(path.c_str(), "r+b");
  std::fseek(fp, -10, SEEK_END);
  std::fputc(0x00, fp);
  std::fputc(0x13, fp);
  std::fclose(fp);
  StateReader bad;
  CHECK(!bad.LoadFromFile(path, &err));
}

// ------------------------------------------------------------------------------------------
class CountingPresenter final : public Presenter {
 public:
  explicit CountingPresenter(std::atomic<int>* c) : count_(c) {}
  const char* Name() const override { return "teste"; }
  bool Present(const Frame& f, const PresentParams&) override {
    if (f.Valid()) ++*count_;
    return true;
  }
  std::atomic<int>* count_;
};

static void TestDemoCoreAndEmulator() {
  // Core direto: escala muda a resolução interna; save/load restaura o estado.
  auto core = CreateDemoCore();
  BootParams bp;
  std::string err;
  CHECK(core->Boot(bp, &err));
  core->SetRenderScale(2.0f);
  core->RunFrame();
  CHECK(core->GetFrame().width == 1280 && core->GetFrame().height == 896);
  core->SetRenderScale(0.5f);
  core->RunFrame();
  CHECK(core->GetFrame().width == 320 && core->GetFrame().height == 224);

  StateWriter w;
  core->SaveState(w);
  StateMeta meta;
  meta.coreId = core->StateId();
  const std::string path = TmpPath("demo.embst");
  CHECK(w.WriteToFile(path, meta, Thumbnail{}, &err));
  const std::vector<uint32_t> before = core->GetFrame().pixels;
  PadState right;
  right.buttons = kPadRight | kPadCross;
  core->SetPad(0, right);
  for (int i = 0; i < 30; ++i) core->RunFrame();
  CHECK(core->GetFrame().pixels != before);
  int16_t audio[4096];
  CHECK(core->ReadAudio(audio, 2048) > 0);
  StateReader r;
  CHECK(r.LoadFromFile(path, &err));
  core->SetPad(0, PadState{});
  CHECK(core->LoadState(r, &err));
  CHECK(core->GetFrame().pixels == before);

  // Emulador com thread real e presenter falso.
  std::atomic<int> presents{0};
  Emulator emu([&](void*) { return std::make_unique<CountingPresenter>(&presents); }, nullptr);
  CoreSettings s;
  s.resolutionScale = 1.0f;
  emu.ApplySettings(s);
  int fakeWindow = 0;
  emu.SetWindow(&fakeWindow);  // antes do Start: aplicada ao iniciar
  BootParams bp2;
  CHECK(emu.Start(CreateDemoCore(), std::move(bp2), &err));
  std::this_thread::sleep_for(std::chrono::milliseconds(250));
  CHECK(presents.load() >= 8);  // ~15 quadros a 60 Hz

  const std::string sp = TmpPath("emu.embst");
  CHECK(emu.SaveState(sp, "SLUS-20312", &err));
  CHECK(emu.LoadState(sp, "SLUS-20312", &err));
  CHECK(!emu.LoadState(sp, "SCES-50051", &err));  // estado de outro jogo é recusado

  emu.SetPaused(true);
  const int p0 = presents.load();
  std::this_thread::sleep_for(std::chrono::milliseconds(150));
  CHECK(presents.load() - p0 <= 3);  // pausado: só redesenhos ocasionais
  emu.SetPaused(false);

  emu.SetWindow(nullptr);  // deve retornar rápido (thread solta a janela)
  const int p1 = presents.load();
  std::this_thread::sleep_for(std::chrono::milliseconds(100));
  CHECK(presents.load() == p1);

  s.speedPercent = 0;  // turbo
  emu.ApplySettings(s);
  emu.SetWindow(&fakeWindow);
  std::this_thread::sleep_for(std::chrono::milliseconds(200));
  CHECK(emu.GetStats().speedPercent > 0.0f || presents.load() > p1);
  emu.Stop();
  CHECK(!emu.IsRunning());
  CHECK(!emu.SaveState(sp, "", &err));
}

int main() {
  TestDisplay();
  TestBios();
  TestDisc();
  TestMemoryCard();
  TestSaveState();
  TestDemoCoreAndEmulator();
  std::printf("%d verificações, %d falha(s)\n", g_checks, g_failures);
  return g_failures == 0 ? 0 : 1;
}
