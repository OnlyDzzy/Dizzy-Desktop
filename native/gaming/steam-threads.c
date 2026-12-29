// Steam expects the current thread's glibc robust-list head. Some PRoot
// sessions expose no head. Keep that fallback local to this thread.
typedef unsigned long word;
extern void *dlsym(void *, const char *);
extern int *__errno_location(void);
#if defined(__aarch64__)
#define GET_ROBUST_LIST 100
#else
#define GET_ROBUST_LIST 274
#endif
extern int gettid(void);
static __thread struct {
    void *next;
    long offset;
    void *pending;
} head;
static __thread void *registered;
static __thread long (*forward)(long,word,word,word,word,word,word);

long syscall(long nr, word a, word b, word c, word d, word e, word f) {
    if (!forward) forward = dlsym((void *)-1, "syscall");
    if (nr == GET_ROBUST_LIST && (!a || a == (word)gettid()) && b && c) {
        int saved = *__errno_location();
        if (!registered) {
            long result = forward(nr,a,b,c,d,e,f);
            if (result == 0 && *(void **)b && *(word *)c == sizeof head) return 0;
            if (result != 0 && (result != -1 || *__errno_location() != 38)) return result;
            head.offset = -32;
            head.next = &head;
            registered = &head;
        }
        *(void **)b = registered;
        *(word *)c = sizeof head;
        *__errno_location() = saved;
        return 0;
    }
    return forward(nr,a,b,c,d,e,f);
}

// PRoot expands /tmp to an Android session directory. Keep both ends
// of the Steam Chromium channel within sockaddr_un.sun_path.
struct address { unsigned short family; char path[108]; };
extern int strncmp(const char *,const char *,word);
static int channel(const char *op,int fd,const struct address *a,unsigned len) {
    int (*next)(int,const struct address *,unsigned)=dlsym((void*)-1,op);
    const char prefix[]="/tmp/";
    if(!a || a->family!=1 || len<32 || len>sizeof *a ||
       strncmp(a->path,prefix,sizeof prefix-1) ||
       (strncmp(a->path,"/tmp/steam_chrome_shmem_",24) &&
        strncmp(a->path,"/tmp/.com.valvesoftware.Steam.",30))) return next(fd,a,len);
    unsigned hash=2166136261u;
    for(unsigned i=sizeof prefix-1;i<len-2 && a->path[i];i++)
        hash=(hash^(unsigned char)a->path[i])*16777619u;
    struct address shortaddr={1,"/tmp/c"};
    for(int i=0;i<8;i++)shortaddr.path[6+i]="0123456789abcdef"[(hash>>(4*i))&15];
    return next(fd,&shortaddr,17);
}
int bind(int fd,const struct address *a,unsigned len){return channel("bind",fd,a,len);}

// Android restricts /proc/net/tcp. Record only this session's own loopback
// clients, keyed by local port. The reader must recheck the live descriptor.
extern int getsockname(int,void*,unsigned*),getpid(void),getppid(void),getuid(void);
extern int open(const char*,int,...),close(int),snprintf(char*,word,const char*,...),dprintf(int,const char*,...);
extern long readlink(const char*,char*,word);
struct ipv4 { unsigned short family,port; unsigned int ip; char pad[8]; };
static void remember(int fd,const struct ipv4 *remote){
    struct ipv4 local;
    unsigned n=sizeof local;
    if(remote->ip!=0x0100007f || getsockname(fd,&local,&n) || local.ip!=remote->ip || !local.port)return;
    char path[80],target[64];
    snprintf(path,sizeof path,"/proc/self/fd/%d",fd);
    long l=readlink(path,target,sizeof target-1);
    if(l<1)return;
    target[l]=0;
    unsigned port=__builtin_bswap16(local.port);
    snprintf(path,sizeof path,"/tmp/loopback/%u",port);
    int out=open(path,0100|01000|1|0400000|02000000,0600);
    if(out<0)return;
    dprintf(out,"%d %d %d %d %s %u\n",getpid(),getppid(),getuid(),fd,target,__builtin_bswap16(remote->port));
    close(out);
}
int connect(int fd,const struct address *a,unsigned len){
    int r=channel("connect",fd,a,len);
    int err=*__errno_location();
    if((!r||err==115)&&a&&a->family==2&&len==16) remember(fd,(const void*)a);
    *__errno_location()=err;
    return r;
}
