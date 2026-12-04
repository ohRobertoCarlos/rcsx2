// SPDX-FileCopyrightText: 2026 RCSX2 contributors
// SPDX-License-Identifier: GPL-3.0+
//
// Leitor de disco físico (IOCtlSrc) para Android: celulares não têm drive de DVD, então não há
// drives para listar e abrir um "drive" sempre falha. Os jogos vêm de imagens (ISO/CHD/CSO)
// pelos leitores de arquivo do próprio PCSX2. Fica fora do core para não exigir patch nele.

#include "common/Error.h"

#include "pcsx2/PrecompiledHeader.h"
#include "pcsx2/CDVD/CDVDdiscReader.h"

IOCtlSrc::IOCtlSrc(std::string filename)
	: m_filename(std::move(filename))
{
}

IOCtlSrc::~IOCtlSrc() = default;

bool IOCtlSrc::Reopen(Error* error)
{
	Error::SetStringView(error, "Physical disc drives are not supported on Android.");
	return false;
}

u32 IOCtlSrc::GetSectorCount() const { return 0; }
const std::vector<toc_entry>& IOCtlSrc::ReadTOC() const { return m_toc; }
bool IOCtlSrc::ReadSectors2048(u32 sector, u32 count, u8* buffer) const { return false; }
bool IOCtlSrc::ReadSectors2352(u32 sector, u32 count, u8* buffer) const { return false; }
bool IOCtlSrc::ReadTrackSubQ(cdvdSubQ* subq) const { return false; }
u32 IOCtlSrc::GetLayerBreakAddress() const { return 0; }
s32 IOCtlSrc::GetMediaType() const { return -1; }
void IOCtlSrc::SetSpindleSpeed(bool restore_defaults) const {}
bool IOCtlSrc::DiscReady() { return false; }
bool IOCtlSrc::ReadDVDInfo() { return false; }
bool IOCtlSrc::ReadCDInfo() { return false; }

std::vector<std::string> GetOpticalDriveList() { return {}; }

void GetValidDrive(std::string& drive)
{
	drive.clear();
}
