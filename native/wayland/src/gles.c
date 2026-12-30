#include <android/log.h>
#include <android/native_window.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <stdlib.h>
#include <string.h>

// Each session owns a context. Dispatch may resume on a different IO worker,
// so no context remains current across JNI calls.
typedef struct {
    EGLDisplay display;
    EGLContext context;
    EGLSurface surface;
    int width, height;
    unsigned char *packed;
    size_t capacity;
} Renderer;

static const char vertex[] =
    "#version 300 es\n"
    "out vec2 uv;"
    "void main(){ vec2 p=vec2((gl_VertexID<<1)&2,gl_VertexID&2);"
    "uv=vec2(p.x,1.0-p.y); gl_Position=vec4(p*2.0-1.0,0.0,1.0); }";
static const char fragment[] =
    "#version 300 es\n"
    "precision highp float; in vec2 uv; uniform sampler2D image; out vec4 color;"
    "void main(){ color=vec4(texture(image,uv).bgr,1.0); }";

static void unbind(Renderer *r) {
    eglMakeCurrent(r->display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
}

void dizzy_gl_free(Renderer *r) {
    if (!r) return;
    if (r->surface) eglDestroySurface(r->display, r->surface);
    if (r->context) eglDestroyContext(r->display, r->context);
    free(r->packed);
    // Android and other windows share the default display.
    free(r);
}

static void attach(GLuint program, GLenum kind, const char *code) {
    GLuint shader = glCreateShader(kind);
    glShaderSource(shader, 1, &code, NULL);
    glCompileShader(shader);
    glAttachShader(program, shader);
    glDeleteShader(shader);
}

Renderer *dizzy_gl_new(ANativeWindow *window) {
    Renderer *r = calloc(1, sizeof(*r));
    if (!r) return NULL;
    EGLConfig cfg;
    EGLint count;
    const EGLint attrs[] = { EGL_SURFACE_TYPE,EGL_WINDOW_BIT, EGL_RENDERABLE_TYPE,EGL_OPENGL_ES3_BIT,
        EGL_RED_SIZE,8, EGL_GREEN_SIZE,8, EGL_BLUE_SIZE,8, EGL_ALPHA_SIZE,8, EGL_NONE };
    const EGLint ctx[] = { EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE };
    r->display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (!r->display || !eglInitialize(r->display,NULL,NULL) ||
        !eglChooseConfig(r->display,attrs,&cfg,1,&count) || !count) goto fail;
    r->context = eglCreateContext(r->display,cfg,EGL_NO_CONTEXT,ctx);
    if (!r->context) goto fail;
    r->surface = eglCreateWindowSurface(r->display,cfg,window,NULL);
    if (!r->surface || !eglMakeCurrent(r->display,r->surface,r->surface,r->context)) goto fail;
    GLuint program = glCreateProgram();
    attach(program,GL_VERTEX_SHADER,vertex);
    attach(program,GL_FRAGMENT_SHADER,fragment);
    glLinkProgram(program);
    GLint linked = 0;
    glGetProgramiv(program,GL_LINK_STATUS,&linked);
    if (!linked) {
        char msg[512] = {0};
        glGetProgramInfoLog(program,sizeof(msg),NULL,msg);
        __android_log_print(ANDROID_LOG_WARN,"DizzyGL","Shader: %s",msg);
        unbind(r);
        goto fail;
    }
    glUseProgram(program);
    GLuint texture;
    glGenTextures(1,&texture);
    glBindTexture(GL_TEXTURE_2D,texture);
    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
    __android_log_print(ANDROID_LOG_INFO,"DizzyGL","GLES 3: %s",glGetString(GL_RENDERER));
    unbind(r);
    return r;
fail:
    __android_log_print(ANDROID_LOG_WARN,"DizzyGL","CPU fallback, EGL %x",eglGetError());
    dizzy_gl_free(r);
    return NULL;
}

// Some GLES drivers copy a strided subimage one row at a time. Submit a
// single contiguous block, reusing the staging memory for this window.
static const void *pack_region(Renderer *r, const unsigned char *pixels,
                               int x, int y, int width, int height) {
    if (x < 0 || y < 0 || width <= 0 || height <= 0 ||
        x > r->width - width || y > r->height - height) return NULL;
    size_t stride = (size_t)r->width * 4;
    const unsigned char *start = pixels + y * stride + x * 4;
    if (width == r->width) return start;
    size_t row = (size_t)width * 4;
    size_t bytes = row * height;
    if (bytes > r->capacity) {
        unsigned char *packed = realloc(r->packed, bytes);
        if (!packed) return NULL;
        r->packed = packed;
        r->capacity = bytes;
    }
    for (int i = 0; i < height; ++i) {
        memcpy(r->packed + row * i, start + stride * i, row);
    }
    return r->packed;
}

int dizzy_gl_draw(Renderer *r, const void *pixels, int width, int height,
                  int x, int y, int upload_width, int upload_height) {
    if (!eglMakeCurrent(r->display,r->surface,r->surface,r->context)) return 0;
    EGLint w=0,h=0;
    eglQuerySurface(r->display,r->surface,EGL_WIDTH,&w);
    eglQuerySurface(r->display,r->surface,EGL_HEIGHT,&h);
    glViewport(0,0,w,h);
    if (width!=r->width || height!=r->height) {
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,width,height,0,GL_RGBA,GL_UNSIGNED_BYTE,pixels);
        r->width=width;
        r->height=height;
    } else {
        const void *data = pack_region(r, pixels, x, y, upload_width, upload_height);
        if (data) {
            glTexSubImage2D(GL_TEXTURE_2D,0,x,y,upload_width,upload_height,GL_RGBA,GL_UNSIGNED_BYTE,data);
        } else {
            glTexSubImage2D(GL_TEXTURE_2D,0,0,0,width,height,GL_RGBA,GL_UNSIGNED_BYTE,pixels);
        }
    }
    glDrawArrays(GL_TRIANGLES,0,3);
    int ok = w>0 && h>0 && glGetError()==GL_NO_ERROR && eglSwapBuffers(r->display,r->surface);
    unbind(r);
    if (!ok) __android_log_print(ANDROID_LOG_WARN,"DizzyGL","Swap failed, CPU fallback");
    return ok;
}
