// Star Catch: a freestanding Win64 D3D9 game. Read back the small render
// target for Wine's shared-memory Wayland surface (no dma-buf required).
typedef unsigned int U;
typedef long long L;
typedef void *H;
typedef struct { int x,y,r,b; } Rect;
typedef struct { U style; L (*proc)(H,U,L,L); int a,b; H instance,icon,cursor,brush; const char *menu,*name; } Class;
typedef struct { U w,h,format,count,samples,quality,swap; H window; U windowed,depth,depthFormat,flags,hz,interval; } Params;
typedef struct { int pitch; H data; } Lock;
#define API __declspec(dllimport)
API H GetModuleHandleA(const char*);
API H LoadLibraryA(const char*);
API H GetProcAddress(H,const char*);
API void ExitProcess(U);
API void Sleep(U);
API unsigned short RegisterClassA(Class*);
API H CreateWindowExA(U,const char*,const char*,U,int,int,int,int,H,H,H,H);
API L DefWindowProcA(H,U,L,L);
API int PeekMessageA(H,H,U,U,U);
API int TranslateMessage(H);
API L DispatchMessageA(H);
API H GetDC(H);
API int ReleaseDC(H,H);
API int GetClientRect(H,Rect*);
API int SetWindowTextA(H,const char*);
API int MessageBoxA(H,const char*,const char*,U);
API int StretchDIBits(H,int,int,int,int,int,int,int,int,H,H,U,U);
API U SetTextColor(H,U);
API int SetBkMode(H,int);
API int TextOutA(H,int,int,const char*,int);

enum { W=320, B=180 };
static U bitmap[]={40,W,-B,0x200001,0,0,0,0,0,0};
static U pixels[B][W];
int _fltused=0;
static H device,back;
static Rect client;
static int x=160,star=160,y=12,playing;
static U score,miss;
static char label[]="Score 000   Miss 0/3    Tap to play";
#define CALL(obj,i,...) ((int (*)(H,...))(*(H**)obj)[i])(obj,__VA_ARGS__)
static int init(H window) {
    H dll=LoadLibraryA("d3d9.dll");
    H (*create)(U)=dll ? (H (*)(U))GetProcAddress(dll,"Direct3DCreate9") : 0;
    H api=create ? create(32) : 0;
    Params p={W,B,22,1,0,0,1,window,1,0,0,1,0,0};
    return api && !CALL(api,16,0,1,window,32,&p,&device) && !CALL(device,18,0,0,0,&back);
}
static Rect shapes[12];
static U colors[12];
static int n;
static void box(int a,int b,int w,int h,U c) {
    shapes[n]=(Rect){a,b,a+w,b+h};
    colors[n++]=0xff000000|c;
}
static void draw(H window) {
    n=0;
    box(0,0,W,B,0x151126);
    box(0,174,W,2,0x8e47a9);
    box(x-22,160,44,6,0x43fada);
    box(x-17,166,34,2,0x1ba5bb);
    box(star-3,y-7,6,14,0xff51b6);
    box(star-7,y-3,14,6,0xff51b6);
    box(star-2,y-2,4,4,0xffedb5);
    Lock lock;
    if(back) {
        for(int i=0;i<n;i++)
            if(((int (*)(H,U,Rect*,U,U,float,U))(*(H**)device)[43])(device,1,&shapes[i],1,colors[i],1.f,0)) { back=0; break; }
        if(back && (CALL(back,13,&lock,0,16) || lock.pitch!=4*W)) back=0;
    }
    if(!back) {
        for(int i=0;i<n;i++)
            for(int j=shapes[i].y;j<shapes[i].b;j++)
                for(int k=shapes[i].x;k<shapes[i].r;k++) pixels[j][k]=colors[i];
    }
    H dc=GetDC(window);
    StretchDIBits(dc,0,0,client.r,client.b,0,0,W,B,back?lock.data:pixels,bitmap,0,0xcc0020);
    if(back) CALL(back,14,0);
    SetBkMode(dc,1);
    SetTextColor(dc,0xffffff);
    label[6]='0'+score/100%10; label[7]='0'+score/10%10; label[8]='0'+score%10;
    label[17]='0'+miss;
    TextOutA(dc,10,8,label,playing?20:sizeof(label)-1);
    TextOutA(dc,10,30,back?"DXVK / Vulkan":"GDI fallback",back?13:12);
    ReleaseDC(window,dc);
}
static L events(H w,U msg,L key,L pos) {
    if(msg==2) ExitProcess(0);
    if(msg==0x201 || msg==0x200) {
        if(client.r>0) x=(short)pos*W/client.r;
        if(x<22)x=22;
        if(x>W-22)x=W-22;
        if(!playing && msg==0x201) {
            playing=1; miss=score=0; y=12; star=160;
        }
    }
    return DefWindowProcA(w,msg,key,pos);
}
static Class cls={0,events,0,0,0,0,0,0,0,"StarCatch"};
void mainCRTStartup(void) {
    cls.instance=GetModuleHandleA(0);
    if(!RegisterClassA(&cls)) ExitProcess(1);
    H w=CreateWindowExA(0,cls.name,"Star Catch - starting DXVK",0x10cf0000,40,40,720,440,0,0,cls.instance,0);
    if(!w) ExitProcess(2);
    if(!init(w)) back=0;
    SetWindowTextA(w,"Star Catch");
    for(;;) {
        L msg[8];
        while(PeekMessageA(msg,0,0,0,1)) { TranslateMessage(msg); DispatchMessageA(msg); }
        GetClientRect(w,&client);
        if(playing && (y+=3+(score>5))>=158) {
            if(star>=x-24 && star<=x+24) score++;
            else miss++;
            y=12; star=12+(star*37+73)%296;
            if(miss==3) {
                playing=0;
                MessageBoxA(w,"Tap the playfield to try again.","Game over",0);
            }
        }
        draw(w);
        Sleep(playing?35:120);
    }
}
