// Apresentação via Vulkan.
//
// O quadro do core (resolução interna) é copiado para uma imagem na GPU e "blitado" para a
// swapchain dentro do retângulo de exibição (formato 4:3/16:9/esticar...), com filtro linear
// (suave) ou nearest (pixels nítidos). O blit faz a conversão RGBA->BGRA quando necessário.
//
// Quando o renderizador GS por hardware existir, ele renderiza direto numa VkImage e este
// presenter só faz o blit final — o upload pela CPU desaparece.
#include <vulkan/vulkan.h>

#include <algorithm>
#include <cstring>
#include <vector>

#include "core/common.h"
#include "core/display.h"
#include "platform/presenters.h"

namespace ember {
namespace {

#define VK_CHECK(expr)                                         \
  do {                                                         \
    VkResult _r = (expr);                                      \
    if (_r != VK_SUCCESS) {                                    \
      EMU_ERR("%s falhou: %d", #expr, int(_r));                \
      return false;                                            \
    }                                                          \
  } while (0)

class VulkanPresenter final : public Presenter {
 public:
  ~VulkanPresenter() override { Destroy(); }
  const char* Name() const override { return "Vulkan"; }

  bool Init(ANativeWindow* window) {
    window_ = window;

    VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
    app.pApplicationName = "RCSX2";
    app.apiVersion = VK_API_VERSION_1_1;
    const char* instExt[] = {VK_KHR_SURFACE_EXTENSION_NAME, VK_KHR_ANDROID_SURFACE_EXTENSION_NAME};
    VkInstanceCreateInfo ici{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
    ici.pApplicationInfo = &app;
    ici.enabledExtensionCount = 2;
    ici.ppEnabledExtensionNames = instExt;
    VK_CHECK(vkCreateInstance(&ici, nullptr, &instance_));

    VkAndroidSurfaceCreateInfoKHR sci{VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR};
    sci.window = window;
    VK_CHECK(vkCreateAndroidSurfaceKHR(instance_, &sci, nullptr, &surface_));

    uint32_t count = 0;
    vkEnumeratePhysicalDevices(instance_, &count, nullptr);
    std::vector<VkPhysicalDevice> gpus(count);
    vkEnumeratePhysicalDevices(instance_, &count, gpus.data());
    for (VkPhysicalDevice gpu : gpus) {
      uint32_t qn = 0;
      vkGetPhysicalDeviceQueueFamilyProperties(gpu, &qn, nullptr);
      std::vector<VkQueueFamilyProperties> qf(qn);
      vkGetPhysicalDeviceQueueFamilyProperties(gpu, &qn, qf.data());
      for (uint32_t i = 0; i < qn; ++i) {
        VkBool32 present = VK_FALSE;
        vkGetPhysicalDeviceSurfaceSupportKHR(gpu, i, surface_, &present);
        if ((qf[i].queueFlags & VK_QUEUE_GRAPHICS_BIT) && present) {
          gpu_ = gpu;
          queueFamily_ = i;
          break;
        }
      }
      if (gpu_) break;
    }
    if (!gpu_) {
      EMU_ERR("Vulkan: nenhuma GPU com fila gráfica + apresentação");
      return false;
    }
    VkPhysicalDeviceProperties props;
    vkGetPhysicalDeviceProperties(gpu_, &props);
    EMU_LOG("Vulkan: %s (API %u.%u)", props.deviceName, VK_VERSION_MAJOR(props.apiVersion),
            VK_VERSION_MINOR(props.apiVersion));

    const float prio = 1.0f;
    VkDeviceQueueCreateInfo qci{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};
    qci.queueFamilyIndex = queueFamily_;
    qci.queueCount = 1;
    qci.pQueuePriorities = &prio;
    const char* devExt[] = {VK_KHR_SWAPCHAIN_EXTENSION_NAME};
    VkDeviceCreateInfo dci{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};
    dci.queueCreateInfoCount = 1;
    dci.pQueueCreateInfos = &qci;
    dci.enabledExtensionCount = 1;
    dci.ppEnabledExtensionNames = devExt;
    VK_CHECK(vkCreateDevice(gpu_, &dci, nullptr, &device_));
    vkGetDeviceQueue(device_, queueFamily_, 0, &queue_);

    VkCommandPoolCreateInfo pci{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
    pci.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
    pci.queueFamilyIndex = queueFamily_;
    VK_CHECK(vkCreateCommandPool(device_, &pci, nullptr, &pool_));
    VkCommandBufferAllocateInfo cai{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
    cai.commandPool = pool_;
    cai.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
    cai.commandBufferCount = 1;
    VK_CHECK(vkAllocateCommandBuffers(device_, &cai, &cmd_));
    VkFenceCreateInfo fci{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
    fci.flags = VK_FENCE_CREATE_SIGNALED_BIT;
    VK_CHECK(vkCreateFence(device_, &fci, nullptr, &fence_));
    VkSemaphoreCreateInfo semi{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
    VK_CHECK(vkCreateSemaphore(device_, &semi, nullptr, &acquireSem_));

    return CreateSwapchain();
  }

  bool Present(const Frame& f, const PresentParams& p) override {
    if (!f.Valid()) return true;
    if (needRecreate_ || swapchain_ == VK_NULL_HANDLE) {
      if (!CreateSwapchain()) return false;
      if (swapchain_ == VK_NULL_HANDLE) return true;  // janela com tamanho 0 (minimizada)
    }

    vkWaitForFences(device_, 1, &fence_, VK_TRUE, UINT64_MAX);
    if (!EnsureSource(f.width, f.height)) return false;

    uint32_t idx = 0;
    VkResult r = vkAcquireNextImageKHR(device_, swapchain_, UINT64_MAX, acquireSem_, VK_NULL_HANDLE, &idx);
    if (r == VK_ERROR_OUT_OF_DATE_KHR) {
      needRecreate_ = true;
      return true;
    }
    if (r != VK_SUCCESS && r != VK_SUBOPTIMAL_KHR) {
      EMU_ERR("vkAcquireNextImageKHR: %d", int(r));
      return false;
    }
    vkResetFences(device_, 1, &fence_);

    std::memcpy(stagingPtr_, f.pixels.data(), size_t(f.width) * f.height * 4);

    const Rect vp = ComputeViewport(int(extent_.width), int(extent_.height), p.aspect, p.gameAspect,
                                    p.integerScaling, p.nativeHeight);

    vkResetCommandBuffer(cmd_, 0);
    VkCommandBufferBeginInfo bi{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
    bi.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
    vkBeginCommandBuffer(cmd_, &bi);

    VkImage dst = swapImages_[idx];
    Barrier(srcImage_, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 0,
            VK_ACCESS_TRANSFER_WRITE_BIT);
    Barrier(dst, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 0, VK_ACCESS_TRANSFER_WRITE_BIT);

    VkBufferImageCopy copy{};
    copy.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
    copy.imageExtent = {f.width, f.height, 1};
    vkCmdCopyBufferToImage(cmd_, staging_, srcImage_, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &copy);

    // Barras pretas fora da área do jogo.
    const VkClearColorValue black{{0.0f, 0.0f, 0.0f, 1.0f}};
    const VkImageSubresourceRange range{VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    vkCmdClearColorImage(cmd_, dst, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, &black, 1, &range);

    Barrier(srcImage_, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
            VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT);
    Barrier(dst, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
            VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_TRANSFER_WRITE_BIT);

    if (vp.w > 0 && vp.h > 0) {
      VkImageBlit blit{};
      blit.srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
      blit.srcOffsets[1] = {int32_t(f.width), int32_t(f.height), 1};
      blit.dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
      blit.dstOffsets[0] = {vp.x, vp.y, 0};
      blit.dstOffsets[1] = {vp.x + vp.w, vp.y + vp.h, 1};
      vkCmdBlitImage(cmd_, srcImage_, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, dst, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                     1, &blit, p.linearFilter ? VK_FILTER_LINEAR : VK_FILTER_NEAREST);
    }
    Barrier(dst, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR, VK_ACCESS_TRANSFER_WRITE_BIT,
            0);
    vkEndCommandBuffer(cmd_);

    const VkPipelineStageFlags waitStage = VK_PIPELINE_STAGE_TRANSFER_BIT;
    VkSubmitInfo si{VK_STRUCTURE_TYPE_SUBMIT_INFO};
    si.waitSemaphoreCount = 1;
    si.pWaitSemaphores = &acquireSem_;
    si.pWaitDstStageMask = &waitStage;
    si.commandBufferCount = 1;
    si.pCommandBuffers = &cmd_;
    si.signalSemaphoreCount = 1;
    si.pSignalSemaphores = &renderSems_[idx];
    VK_CHECK(vkQueueSubmit(queue_, 1, &si, fence_));

    VkPresentInfoKHR pi{VK_STRUCTURE_TYPE_PRESENT_INFO_KHR};
    pi.waitSemaphoreCount = 1;
    pi.pWaitSemaphores = &renderSems_[idx];
    pi.swapchainCount = 1;
    pi.pSwapchains = &swapchain_;
    pi.pImageIndices = &idx;
    r = vkQueuePresentKHR(queue_, &pi);
    if (r == VK_ERROR_OUT_OF_DATE_KHR) needRecreate_ = true;
    else if (r == VK_SUBOPTIMAL_KHR) {
      // No Android, SUBOPTIMAL vem em todo quadro quando a tela está girada (currentTransform !=
      // IDENTITY): recriar não resolve e virava um laço de recriação. Só recria se o tamanho mudou;
      // a rotação fica a cargo do compositor (pré-rotação própria: futuro renderizador GS).
      VkSurfaceCapabilitiesKHR caps;
      if (vkGetPhysicalDeviceSurfaceCapabilitiesKHR(gpu_, surface_, &caps) == VK_SUCCESS &&
          caps.currentExtent.width != UINT32_MAX &&
          (caps.currentExtent.width != extent_.width || caps.currentExtent.height != extent_.height))
        needRecreate_ = true;
    } else if (r != VK_SUCCESS) {
      EMU_ERR("vkQueuePresentKHR: %d", int(r));
      return r != VK_ERROR_DEVICE_LOST && r != VK_ERROR_SURFACE_LOST_KHR;
    }
    return true;
  }

 private:
  void Barrier(VkImage img, VkImageLayout from, VkImageLayout to, VkAccessFlags srcAccess, VkAccessFlags dstAccess) {
    VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
    b.oldLayout = from;
    b.newLayout = to;
    b.srcAccessMask = srcAccess;
    b.dstAccessMask = dstAccess;
    b.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    b.image = img;
    b.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    vkCmdPipelineBarrier(cmd_, VK_PIPELINE_STAGE_TRANSFER_BIT | VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
                         VK_PIPELINE_STAGE_TRANSFER_BIT | VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, 0, 0, nullptr, 0,
                         nullptr, 1, &b);
  }

  int32_t FindMemoryType(uint32_t bits, VkMemoryPropertyFlags want) {
    VkPhysicalDeviceMemoryProperties mp;
    vkGetPhysicalDeviceMemoryProperties(gpu_, &mp);
    for (uint32_t i = 0; i < mp.memoryTypeCount; ++i)
      if ((bits & (1u << i)) && (mp.memoryTypes[i].propertyFlags & want) == want) return int32_t(i);
    return -1;
  }

  bool CreateSwapchain() {
    vkDeviceWaitIdle(device_);
    needRecreate_ = false;

    VkSurfaceCapabilitiesKHR caps;
    VK_CHECK(vkGetPhysicalDeviceSurfaceCapabilitiesKHR(gpu_, surface_, &caps));
    VkExtent2D extent = caps.currentExtent;
    if (extent.width == UINT32_MAX) {
      extent.width = uint32_t(ANativeWindow_getWidth(window_));
      extent.height = uint32_t(ANativeWindow_getHeight(window_));
    }
    if (extent.width == 0 || extent.height == 0) {
      DestroySwapchain();
      return true;
    }
    if ((caps.supportedUsageFlags & VK_IMAGE_USAGE_TRANSFER_DST_BIT) == 0) {
      EMU_ERR("Vulkan: swapchain sem TRANSFER_DST");
      return false;
    }

    uint32_t nf = 0;
    vkGetPhysicalDeviceSurfaceFormatsKHR(gpu_, surface_, &nf, nullptr);
    std::vector<VkSurfaceFormatKHR> formats(nf);
    vkGetPhysicalDeviceSurfaceFormatsKHR(gpu_, surface_, &nf, formats.data());
    if (formats.empty()) return false;
    VkSurfaceFormatKHR chosen = formats[0];
    for (const auto& sf : formats) {
      if (sf.format == VK_FORMAT_R8G8B8A8_UNORM || sf.format == VK_FORMAT_B8G8R8A8_UNORM) {
        chosen = sf;
        break;
      }
    }
    VkFormatProperties fp;
    vkGetPhysicalDeviceFormatProperties(gpu_, chosen.format, &fp);
    if ((fp.optimalTilingFeatures & VK_FORMAT_FEATURE_BLIT_DST_BIT) == 0) {
      EMU_ERR("Vulkan: formato %d da swapchain não aceita blit", int(chosen.format));
      return false;
    }

    VkCompositeAlphaFlagBitsKHR alpha = VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR;
    for (VkCompositeAlphaFlagBitsKHR a : {VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR, VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR,
                                          VK_COMPOSITE_ALPHA_PRE_MULTIPLIED_BIT_KHR,
                                          VK_COMPOSITE_ALPHA_POST_MULTIPLIED_BIT_KHR}) {
      if (caps.supportedCompositeAlpha & a) {
        alpha = a;
        break;
      }
    }

    uint32_t images = std::max(caps.minImageCount, 3u);
    if (caps.maxImageCount > 0) images = std::min(images, caps.maxImageCount);

    VkSwapchainCreateInfoKHR ci{VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR};
    ci.surface = surface_;
    ci.minImageCount = images;
    ci.imageFormat = chosen.format;
    ci.imageColorSpace = chosen.colorSpace;
    ci.imageExtent = extent;
    ci.imageArrayLayers = 1;
    ci.imageUsage = VK_IMAGE_USAGE_TRANSFER_DST_BIT;
    ci.imageSharingMode = VK_SHARING_MODE_EXCLUSIVE;
    ci.preTransform = (caps.supportedTransforms & VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR)
                          ? VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR
                          : caps.currentTransform;
    ci.compositeAlpha = alpha;
    ci.presentMode = VK_PRESENT_MODE_FIFO_KHR;  // sempre disponível; sem tearing
    ci.clipped = VK_TRUE;
    ci.oldSwapchain = swapchain_;
    VkSwapchainKHR newSwap = VK_NULL_HANDLE;
    VK_CHECK(vkCreateSwapchainKHR(device_, &ci, nullptr, &newSwap));
    DestroySwapchain();
    swapchain_ = newSwap;
    extent_ = extent;

    uint32_t n = 0;
    vkGetSwapchainImagesKHR(device_, swapchain_, &n, nullptr);
    swapImages_.resize(n);
    vkGetSwapchainImagesKHR(device_, swapchain_, &n, swapImages_.data());
    VkSemaphoreCreateInfo semi{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
    renderSems_.resize(n, VK_NULL_HANDLE);
    for (auto& s : renderSems_) VK_CHECK(vkCreateSemaphore(device_, &semi, nullptr, &s));
    EMU_LOG("Vulkan: swapchain %ux%u, %u imagens", extent.width, extent.height, n);
    return true;
  }

  void DestroySwapchain() {
    if (!device_) return;
    for (auto s : renderSems_) vkDestroySemaphore(device_, s, nullptr);
    renderSems_.clear();
    swapImages_.clear();
    if (swapchain_) vkDestroySwapchainKHR(device_, swapchain_, nullptr);
    swapchain_ = VK_NULL_HANDLE;
  }

  bool EnsureSource(uint32_t w, uint32_t h) {
    if (srcImage_ && srcW_ == w && srcH_ == h) return true;
    vkDeviceWaitIdle(device_);
    DestroySource();

    VkImageCreateInfo ii{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
    ii.imageType = VK_IMAGE_TYPE_2D;
    ii.format = VK_FORMAT_R8G8B8A8_UNORM;
    ii.extent = {w, h, 1};
    ii.mipLevels = 1;
    ii.arrayLayers = 1;
    ii.samples = VK_SAMPLE_COUNT_1_BIT;
    ii.tiling = VK_IMAGE_TILING_OPTIMAL;
    ii.usage = VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
    ii.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    VK_CHECK(vkCreateImage(device_, &ii, nullptr, &srcImage_));
    VkMemoryRequirements req;
    vkGetImageMemoryRequirements(device_, srcImage_, &req);
    int32_t type = FindMemoryType(req.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
    if (type < 0) type = FindMemoryType(req.memoryTypeBits, 0);
    VkMemoryAllocateInfo ai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
    ai.allocationSize = req.size;
    ai.memoryTypeIndex = uint32_t(type);
    VK_CHECK(vkAllocateMemory(device_, &ai, nullptr, &srcMem_));
    VK_CHECK(vkBindImageMemory(device_, srcImage_, srcMem_, 0));

    VkBufferCreateInfo bci{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
    bci.size = VkDeviceSize(w) * h * 4;
    bci.usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT;
    bci.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    VK_CHECK(vkCreateBuffer(device_, &bci, nullptr, &staging_));
    vkGetBufferMemoryRequirements(device_, staging_, &req);
    type = FindMemoryType(req.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
    if (type < 0) {
      EMU_ERR("Vulkan: sem memória host-coherent");
      return false;
    }
    ai.allocationSize = req.size;
    ai.memoryTypeIndex = uint32_t(type);
    VK_CHECK(vkAllocateMemory(device_, &ai, nullptr, &stagingMem_));
    VK_CHECK(vkBindBufferMemory(device_, staging_, stagingMem_, 0));
    VK_CHECK(vkMapMemory(device_, stagingMem_, 0, VK_WHOLE_SIZE, 0, &stagingPtr_));
    srcW_ = w;
    srcH_ = h;
    return true;
  }

  void DestroySource() {
    if (!device_) return;
    if (stagingPtr_) vkUnmapMemory(device_, stagingMem_);
    stagingPtr_ = nullptr;
    if (staging_) vkDestroyBuffer(device_, staging_, nullptr);
    if (stagingMem_) vkFreeMemory(device_, stagingMem_, nullptr);
    if (srcImage_) vkDestroyImage(device_, srcImage_, nullptr);
    if (srcMem_) vkFreeMemory(device_, srcMem_, nullptr);
    staging_ = VK_NULL_HANDLE;
    stagingMem_ = srcMem_ = VK_NULL_HANDLE;
    srcImage_ = VK_NULL_HANDLE;
    srcW_ = srcH_ = 0;
  }

  void Destroy() {
    if (device_) {
      vkDeviceWaitIdle(device_);
      DestroySource();
      DestroySwapchain();
      if (acquireSem_) vkDestroySemaphore(device_, acquireSem_, nullptr);
      if (fence_) vkDestroyFence(device_, fence_, nullptr);
      if (pool_) vkDestroyCommandPool(device_, pool_, nullptr);
      vkDestroyDevice(device_, nullptr);
      device_ = VK_NULL_HANDLE;
    }
    if (surface_) vkDestroySurfaceKHR(instance_, surface_, nullptr);
    if (instance_) vkDestroyInstance(instance_, nullptr);
    surface_ = VK_NULL_HANDLE;
    instance_ = VK_NULL_HANDLE;
  }

  ANativeWindow* window_ = nullptr;
  VkInstance instance_ = VK_NULL_HANDLE;
  VkSurfaceKHR surface_ = VK_NULL_HANDLE;
  VkPhysicalDevice gpu_ = VK_NULL_HANDLE;
  uint32_t queueFamily_ = 0;
  VkDevice device_ = VK_NULL_HANDLE;
  VkQueue queue_ = VK_NULL_HANDLE;
  VkCommandPool pool_ = VK_NULL_HANDLE;
  VkCommandBuffer cmd_ = VK_NULL_HANDLE;
  VkFence fence_ = VK_NULL_HANDLE;
  VkSemaphore acquireSem_ = VK_NULL_HANDLE;
  std::vector<VkSemaphore> renderSems_;
  VkSwapchainKHR swapchain_ = VK_NULL_HANDLE;
  VkExtent2D extent_{};
  std::vector<VkImage> swapImages_;
  bool needRecreate_ = false;

  VkImage srcImage_ = VK_NULL_HANDLE;
  VkDeviceMemory srcMem_ = VK_NULL_HANDLE;
  VkBuffer staging_ = VK_NULL_HANDLE;
  VkDeviceMemory stagingMem_ = VK_NULL_HANDLE;
  void* stagingPtr_ = nullptr;
  uint32_t srcW_ = 0, srcH_ = 0;
};

}  // namespace

std::unique_ptr<Presenter> CreateVulkanPresenter(ANativeWindow* window) {
  auto p = std::make_unique<VulkanPresenter>();
  if (!p->Init(window)) return nullptr;
  return p;
}

}  // namespace ember
