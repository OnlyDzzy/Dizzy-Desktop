// Short-lived glibc program run on the private XWayland display before the
// application starts. Only the guest version uses FEX. No Android libraries.
#include <dlfcn.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>
#define VK_NO_PROTOTYPES
#include <vulkan/vulkan.h>
typedef void Display;
typedef unsigned long Window, VisualID;
#include <vulkan/vulkan_xlib.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES2/gl2.h>

#ifdef __aarch64__
__asm__(".global _start\n_start:\n"
        "mov x5,x0\nldr x1,[sp]\nadd x2,sp,#8\nmov x6,sp\n"
        "adr x0,main\nmov x3,xzr\nmov x4,xzr\nbl __libc_start_main\nbrk #0\n");
#else
__asm__(".global _start\n_start:\n"
        "xor %ebp,%ebp\nmov %rdx,%r9\npop %rsi\nmov %rsp,%rdx\n"
        "and $-16,%rsp\npush %rax\npush %rsp\nxor %r8d,%r8d\nxor %ecx,%ecx\n"
        "lea main(%rip),%rdi\ncall __libc_start_main\nhlt\n");
#endif

#define CHECK(test, code) do { if (!(test)) { printf("failed %s\n", #test); return code; } } while (0)
#define LOAD(lib, type, fn) type fn = (type)dlsym(lib,#fn); CHECK(fn, 11)
#define VK(fn) LOAD(vulkan, PFN_##fn, fn)
#define CALL(expr) do { VkResult r = (expr); if (r != VK_SUCCESS) { \
    printf("failed %s: %d\n", #expr, r); return 22; } } while (0)

enum { SIDE = 64 };
static Display *display;
static Window window;
static void *(*get_image)(Display*, Window, int, int, unsigned, unsigned, unsigned long, int);
static unsigned long (*pixel)(void*, int, int);
static int (*destroy_image)(void*);

static int open_window(void) {
    void *x = dlopen("libX11.so.6", RTLD_NOW);
    CHECK(x, 10);
    typedef Display *(*Open)(const char*);
    typedef Window (*Root)(Display*);
    typedef Window (*Create)(Display*, Window, int, int, unsigned, unsigned, unsigned, unsigned long, unsigned long);
    typedef int (*Map)(Display*, Window);
    typedef int (*Sync)(Display*, int);
    LOAD(x, Open, XOpenDisplay);
    LOAD(x, Root, XDefaultRootWindow);
    LOAD(x, Create, XCreateSimpleWindow);
    LOAD(x, Map, XMapWindow);
    LOAD(x, Sync, XSync);
    get_image = dlsym(x, "XGetImage");
    pixel = dlsym(x, "XGetPixel");
    destroy_image = dlsym(x, "XDestroyImage");
    CHECK(get_image && pixel && destroy_image, 12);
    display = XOpenDisplay(NULL);
    CHECK(display, 13);
    window = XCreateSimpleWindow(display, XDefaultRootWindow(display), 0, 0, SIDE, SIDE, 0, 0, 0);
    CHECK(window, 14);
    XMapWindow(display, window);
    XSync(display, 0);
    return 0;
}

// A swap can complete before X processes the queued request. Check the
// visible pixel on our own window, not the contents of the GL back buffer.
static int visible(int frame) {
    const unsigned long expected = frame ? 0x00ff00 : 0xff00ff;
    for (int i = 0; i < 50; i++) {
        void *image = get_image(display, window, SIDE / 2, SIDE / 2, 1, 1, ~0UL, 2);
        if (!image) return 0;
        unsigned long value = pixel(image, 0, 0) & 0xffffff;
        destroy_image(image);
        if (value == expected) return 1;
        usleep(10000);
    }
    return 0;
}

#ifdef __aarch64__
static int check_egl(int software) {
    void *egl = dlopen("libEGL.so.1", RTLD_NOW);
    void *gles = dlopen("libGLESv2.so.2", RTLD_NOW);
    CHECK(egl && gles, 40);
    LOAD(egl, PFNEGLGETPLATFORMDISPLAYPROC, eglGetPlatformDisplay);
    LOAD(egl, PFNEGLINITIALIZEPROC, eglInitialize);
    LOAD(egl, PFNEGLCHOOSECONFIGPROC, eglChooseConfig);
    LOAD(egl, PFNEGLCREATECONTEXTPROC, eglCreateContext);
    LOAD(egl, PFNEGLCREATEPLATFORMWINDOWSURFACEPROC, eglCreatePlatformWindowSurface);
    LOAD(egl, PFNEGLMAKECURRENTPROC, eglMakeCurrent);
    LOAD(egl, PFNEGLSWAPBUFFERSPROC, eglSwapBuffers);
    LOAD(gles, PFNGLGETSTRINGPROC, glGetString);
    LOAD(gles, PFNGLCLEARCOLORPROC, glClearColor);
    LOAD(gles, PFNGLCLEARPROC, glClear);
    EGLDisplay d = eglGetPlatformDisplay(EGL_PLATFORM_X11_KHR, display, NULL);
    CHECK(d && eglInitialize(d, NULL, NULL), 41);
    const EGLint attr[] = { EGL_SURFACE_TYPE,EGL_WINDOW_BIT, EGL_RENDERABLE_TYPE,EGL_OPENGL_ES2_BIT,
        EGL_RED_SIZE,8, EGL_GREEN_SIZE,8, EGL_BLUE_SIZE,8, EGL_NONE };
    EGLConfig cfg;
    EGLint count;
    CHECK(eglChooseConfig(d, attr, &cfg, 1, &count) && count, 42);
    EGLSurface s = eglCreatePlatformWindowSurface(d, cfg, &window, NULL);
    CHECK(s, 43);
    const EGLint version[] = { EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE };
    EGLContext ctx = eglCreateContext(d, cfg, EGL_NO_CONTEXT, version);
    CHECK(ctx && eglMakeCurrent(d, s, s, ctx), 44);
    const char *name = (const char *)glGetString(GL_RENDERER);
    CHECK(name, 45);
    printf("EGL %s\n", name);
    CHECK(strstr(name,"zink") && (software || (strstr(name,"Adreno") &&
          !strstr(name,"llvmpipe") && !strstr(name,"lavapipe") && !strstr(name,"SwiftShader"))), 46);
    for (int i = 0; i < 2; i++) {
        glClearColor(!i, i, !i, 1);
        glClear(GL_COLOR_BUFFER_BIT);
        CHECK(eglSwapBuffers(d,s) && visible(i), 47);
    }
    puts("EGL_X11_OK");
    return 0;
}
#endif

static int check_vulkan(int software) {
    void *vulkan = dlopen("libvulkan.so.1", RTLD_NOW);
    if (!vulkan) { puts(dlerror()); return 20; }
#ifdef __x86_64__
    CHECK(dlsym(vulkan,"fexfn_pack_vkCreateInstance"), 21);
    puts("FEX_VULKAN");
#endif
    VK(vkCreateInstance);
    VK(vkEnumeratePhysicalDevices);
    VK(vkGetPhysicalDeviceProperties);
    VK(vkGetPhysicalDeviceQueueFamilyProperties);
    VK(vkCreateXlibSurfaceKHR);
    VK(vkGetPhysicalDeviceSurfaceSupportKHR);
    VK(vkGetPhysicalDeviceSurfaceCapabilitiesKHR);
    VK(vkGetPhysicalDeviceSurfaceFormatsKHR);
    VK(vkCreateDevice);
    VK(vkCreateSwapchainKHR);
    VK(vkGetSwapchainImagesKHR);
    VK(vkGetDeviceQueue);
    VK(vkCreateCommandPool);
    VK(vkAllocateCommandBuffers);
    VK(vkCreateFence);
    VK(vkAcquireNextImageKHR);
    VK(vkWaitForFences);
    VK(vkBeginCommandBuffer);
    VK(vkCmdPipelineBarrier);
    VK(vkCmdClearColorImage);
    VK(vkEndCommandBuffer);
    VK(vkQueueSubmit);
    VK(vkQueuePresentKHR);
    VK(vkQueueWaitIdle);
    VK(vkDestroyFence);
    VK(vkDestroyCommandPool);
    VK(vkDestroySwapchainKHR);
    VK(vkDestroyDevice);
    VK(vkDestroySurfaceKHR);
    VK(vkDestroyInstance);
    const char *ext[] = { VK_KHR_SURFACE_EXTENSION_NAME, VK_KHR_XLIB_SURFACE_EXTENSION_NAME };
    VkApplicationInfo app = {.sType=VK_STRUCTURE_TYPE_APPLICATION_INFO, .apiVersion=VK_API_VERSION_1_1};
    VkInstanceCreateInfo ci = {.sType=VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO,.pApplicationInfo=&app,
        .enabledExtensionCount=2,.ppEnabledExtensionNames=ext};
    VkInstance instance;
    CALL(vkCreateInstance(&ci, NULL, &instance));
    VkPhysicalDevice gpu;
    uint32_t count=1;
    CALL(vkEnumeratePhysicalDevices(instance,&count,&gpu));
    CHECK(count==1, 23);
    VkPhysicalDeviceProperties props;
    vkGetPhysicalDeviceProperties(gpu,&props);
    printf("Vulkan %u.%u %s\n", VK_VERSION_MAJOR(props.apiVersion), VK_VERSION_MINOR(props.apiVersion), props.deviceName);
    CHECK(props.apiVersion >= VK_API_VERSION_1_1, 24);
    CHECK(software ? props.deviceType==VK_PHYSICAL_DEVICE_TYPE_CPU :
        (props.vendorID==0x5143 && props.deviceType==VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU &&
        strstr(props.deviceName,"Adreno")), 25);
    VkXlibSurfaceCreateInfoKHR surfaceInfo = {.sType=VK_STRUCTURE_TYPE_XLIB_SURFACE_CREATE_INFO_KHR,
        .dpy=display,.window=window};
    VkSurfaceKHR surface;
    CALL(vkCreateXlibSurfaceKHR(instance,&surfaceInfo,NULL,&surface));
    VkQueueFamilyProperties families[32];
    count=32;
    vkGetPhysicalDeviceQueueFamilyProperties(gpu,&count,families);
    uint32_t q=0;
    for (; q<count; q++) {
        VkBool32 supported=0;
        CALL(vkGetPhysicalDeviceSurfaceSupportKHR(gpu,q,surface,&supported));
        if (supported && (families[q].queueFlags & VK_QUEUE_GRAPHICS_BIT)) break;
    }
    CHECK(q<count, 26);
    VkSurfaceCapabilitiesKHR caps;
    CALL(vkGetPhysicalDeviceSurfaceCapabilitiesKHR(gpu,surface,&caps));
    CHECK(caps.supportedUsageFlags & VK_IMAGE_USAGE_TRANSFER_DST_BIT, 27);
    VkSurfaceFormatKHR formats[64];
    count=64;
    CALL(vkGetPhysicalDeviceSurfaceFormatsKHR(gpu,surface,&count,formats));
    CHECK(count, 28);
    float priority=1;
    VkDeviceQueueCreateInfo qi={.sType=VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO,
        .queueFamilyIndex=q,.queueCount=1,.pQueuePriorities=&priority};
    const char *swap = VK_KHR_SWAPCHAIN_EXTENSION_NAME;
    VkDeviceCreateInfo deviceInfo={.sType=VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO,
        .pQueueCreateInfos=&qi,.queueCreateInfoCount=1,.enabledExtensionCount=1,.ppEnabledExtensionNames=&swap};
    VkDevice device;
    CALL(vkCreateDevice(gpu,&deviceInfo,NULL,&device));
    VkQueue queue;
    vkGetDeviceQueue(device,q,0,&queue);
    VkSwapchainCreateInfoKHR sc={.sType=VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR,
        .surface=surface,.minImageCount=caps.minImageCount,.imageFormat=formats[0].format,
        .imageColorSpace=formats[0].colorSpace,.imageExtent={SIDE,SIDE},.imageArrayLayers=1,
        .imageUsage=VK_IMAGE_USAGE_TRANSFER_DST_BIT|VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT,
        .preTransform=caps.currentTransform,.compositeAlpha=VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR,
        .presentMode=VK_PRESENT_MODE_FIFO_KHR,.clipped=VK_TRUE};
    VkSwapchainKHR chain;
    CALL(vkCreateSwapchainKHR(device,&sc,NULL,&chain));
    VkImage images[16];
    count=16;
    CALL(vkGetSwapchainImagesKHR(device,chain,&count,images));
    VkCommandPoolCreateInfo poolInfo={.sType=VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,.queueFamilyIndex=q};
    VkCommandPool pool;
    CALL(vkCreateCommandPool(device,&poolInfo,NULL,&pool));
    for (int i=0;i<2;i++) {
        uint32_t index;
        VkFenceCreateInfo fi={.sType=VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
        VkFence acquired;
        CALL(vkCreateFence(device,&fi,NULL,&acquired));
        CALL(vkAcquireNextImageKHR(device,chain,2000000000,VK_NULL_HANDLE,acquired,&index));
        CALL(vkWaitForFences(device,1,&acquired,VK_TRUE,2000000000));
        CHECK(index<count, 29);
        VkCommandBufferAllocateInfo alloc={.sType=VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,
            .commandPool=pool,.level=VK_COMMAND_BUFFER_LEVEL_PRIMARY,.commandBufferCount=1};
        VkCommandBuffer cmd;
        CALL(vkAllocateCommandBuffers(device,&alloc,&cmd));
        VkCommandBufferBeginInfo begin={.sType=VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        CALL(vkBeginCommandBuffer(cmd,&begin));
        VkImageMemoryBarrier barrier={.sType=VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER,
            .oldLayout=VK_IMAGE_LAYOUT_UNDEFINED,.newLayout=VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
            .srcQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED,.dstQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED,
            .dstAccessMask=VK_ACCESS_TRANSFER_WRITE_BIT,.image=images[index],
            .subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1}};
        vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,VK_PIPELINE_STAGE_TRANSFER_BIT,0,
            0,NULL,0,NULL,1,&barrier);
        VkClearColorValue color={.float32={!i,i,!i,1}};
        vkCmdClearColorImage(cmd,images[index],barrier.newLayout,&color,1,&barrier.subresourceRange);
        barrier.oldLayout=barrier.newLayout;
        barrier.newLayout=VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
        barrier.srcAccessMask=VK_ACCESS_TRANSFER_WRITE_BIT;
        barrier.dstAccessMask=0;
        vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_TRANSFER_BIT,VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,0,
            0,NULL,0,NULL,1,&barrier);
        CALL(vkEndCommandBuffer(cmd));
        VkSubmitInfo submit={.sType=VK_STRUCTURE_TYPE_SUBMIT_INFO,.commandBufferCount=1,.pCommandBuffers=&cmd};
        CALL(vkQueueSubmit(queue,1,&submit,VK_NULL_HANDLE));
        CALL(vkQueueWaitIdle(queue));
        VkPresentInfoKHR present={.sType=VK_STRUCTURE_TYPE_PRESENT_INFO_KHR,
            .swapchainCount=1,.pSwapchains=&chain,.pImageIndices=&index};
        CALL(vkQueuePresentKHR(queue,&present));
        CALL(vkQueueWaitIdle(queue));
        CHECK(visible(i), 30);
        vkDestroyFence(device,acquired,NULL);
    }
    vkDestroyCommandPool(device,pool,NULL);
    vkDestroySwapchainKHR(device,chain,NULL);
    vkDestroyDevice(device,NULL);
    vkDestroySurfaceKHR(instance,surface,NULL);
    vkDestroyInstance(instance,NULL);
    puts("VK_X11_OK");
    return 0;
}

int main(int argc, char **argv) {
    int software=argc==2 && !strcmp(argv[1],"software");
    int rc=open_window();
    if (!rc) rc=check_vulkan(software);
#ifdef __aarch64__
    if (!rc) rc=check_egl(software);
#endif
    printf("window=%d\n",rc);
    return rc;
}
