# Frontend Android do PCSX2, incluído pelo CMake do core via -DPCSX2_EXTERNAL_FRONTEND_DIR.
# Gera libcore.so com o core inteiro (--whole-archive) para que o --no-undefined do NDK
# acuse qualquer símbolo faltando já no link, e não só em tempo de execução.

add_library(ps2core SHARED
	AndroidAudio.cpp
	AndroidCDVD.cpp
	AndroidHost.cpp
	AndroidJni.cpp
)
set_target_properties(ps2core PROPERTIES OUTPUT_NAME core)

target_include_directories(ps2core PRIVATE
	"${CMAKE_BINARY_DIR}/common/include"
	"${CMAKE_SOURCE_DIR}/pcsx2"
)

# libwebp estático depende de libsharpyuv, que o FindWebP do PCSX2 não inclui.
find_library(SHARPYUV_LIBRARY sharpyuv REQUIRED)

target_link_libraries(ps2core PRIVATE
	PCSX2_FLAGS
	-Wl,--whole-archive PCSX2 common -Wl,--no-whole-archive
	${SHARPYUV_LIBRARY}
	aaudio
	android
	log
)
