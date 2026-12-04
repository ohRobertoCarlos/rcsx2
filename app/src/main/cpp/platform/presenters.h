#pragma once

#include <android/native_window.h>

#include <memory>

#include "core/emulator.h"

namespace ember {

// Vulkan 1.1: upload do quadro + vkCmdBlitImage para a área calculada (aspecto/escala).
std::unique_ptr<Presenter> CreateVulkanPresenter(ANativeWindow* window);

// Fallback por software (ANativeWindow_lock), para GPUs/drivers sem suporte adequado.
std::unique_ptr<Presenter> CreateSoftwarePresenter(ANativeWindow* window);

std::unique_ptr<AudioOutput> CreateAAudioOutput();

}  // namespace ember
