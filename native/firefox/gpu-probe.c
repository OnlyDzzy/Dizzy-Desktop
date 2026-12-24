// ARM64 glibc program run inside the same PRoot and library prefix as Firefox.
#include <vulkan/vulkan.h>
#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <stdio.h>
#include <string.h>
#include <dlfcn.h>
#include <time.h>

__asm__(".global _start\n_start:\n"
        "mov x5,x0\nldr x1,[sp]\nadd x2,sp,#8\nmov x6,sp\n"
        "adr x0,main\nmov x3,xzr\nmov x4,xzr\nbl __libc_start_main\nbrk #0\n");

static double seconds(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec + t.tv_nsec / 1e9;
}

static int probe(int software, int benchmark) {
    void *icd = dlopen(software ? "libvulkan_lvp.so" : "libvulkan_freedreno.so", RTLD_NOW);
    if (!icd) { puts(dlerror()); return 10; }
    puts("ICD loaded");
    VkApplicationInfo app = {.sType=VK_STRUCTURE_TYPE_APPLICATION_INFO, .apiVersion=VK_API_VERSION_1_1};
    VkInstanceCreateInfo ci = {.sType=VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO,.pApplicationInfo=&app};
    VkInstance instance;
    VkResult result = vkCreateInstance(&ci, NULL, &instance);
    if (result != VK_SUCCESS) { printf("Vulkan error %d\n", result); return 11; }
    VkPhysicalDevice gpu;
    uint32_t count=1;
    if (vkEnumeratePhysicalDevices(instance,&count,&gpu)!=VK_SUCCESS || !count) return 12;
    VkPhysicalDeviceProperties props;
    vkGetPhysicalDeviceProperties(gpu,&props);
    printf("Vulkan %u.%u %s\n",VK_VERSION_MAJOR(props.apiVersion),VK_VERSION_MINOR(props.apiVersion),props.deviceName);
    vkDestroyInstance(instance,NULL);
    if (!software && (props.vendorID!=0x5143 || props.deviceType==VK_PHYSICAL_DEVICE_TYPE_CPU)) return 13;
    EGLDisplay display = eglGetPlatformDisplay(0x31DD /* EGL_PLATFORM_SURFACELESS_MESA */, NULL, NULL);
    if (!eglInitialize(display,NULL,NULL)) return 14;
    EGLConfig cfg;
    EGLint n=0;
    const EGLint attr[]={EGL_SURFACE_TYPE,EGL_PBUFFER_BIT,EGL_RENDERABLE_TYPE,EGL_OPENGL_ES2_BIT,
        EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_NONE};
    const EGLint size[]={EGL_WIDTH,4,EGL_HEIGHT,4,EGL_NONE};
    const EGLint version[]={EGL_CONTEXT_CLIENT_VERSION,2,EGL_NONE};
    if (!eglChooseConfig(display,attr,&cfg,1,&n) || !n) return 15;
    EGLSurface surface=eglCreatePbufferSurface(display,cfg,size);
    EGLContext ctx=eglCreateContext(display,cfg,EGL_NO_CONTEXT,version);
    if (!surface || !ctx || !eglMakeCurrent(display,surface,surface,ctx)) return 16;
    const char *renderer=(const char *)glGetString(GL_RENDERER);
    if (!renderer) return 17;
    printf("EGL %s\n",renderer);
    if (!strstr(renderer,"zink") || (!software && !strstr(renderer,"Adreno"))) return 18;
    unsigned char rgba[4]={0};
    glClearColor(1,0,1,1);
    glClear(GL_COLOR_BUFFER_BIT);
    glReadPixels(0,0,1,1,GL_RGBA,GL_UNSIGNED_BYTE,rgba);
    if (glGetError()!=GL_NO_ERROR || rgba[0]!=255 || rgba[1]!=0 || rgba[2]!=255) return 19;
    puts("ZINK_OK");
    if (benchmark) {
        const int frames = 120;
        double begin = seconds();
        for (int i = 0; i < frames; i++) {
            glClearColor((i & 31) / 31.0f, 0.15f, 0.8f, 1.0f);
            glClear(GL_COLOR_BUFFER_BIT);
            glFinish();
        }
        double elapsed = seconds() - begin;
        printf("BENCHMARK %d frames %.3f seconds %.1f FPS %.2f ms/frame\n",
            frames, elapsed, frames / elapsed, elapsed * 1000.0 / frames);
        if (glGetError() != GL_NO_ERROR || elapsed <= 0.0) return 20;
    }
    eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
    eglDestroySurface(display,surface);
    eglDestroyContext(display,ctx);
    eglTerminate(display);
    return 0;
}
int main(int argc, char **argv) {
    int software = argc > 1 && !strcmp(argv[1], "software");
    int benchmark = argc > 1 && !strcmp(argv[1], "benchmark");
    int code=probe(software, benchmark);
    printf("probe=%d\n",code);
    return code;
}
