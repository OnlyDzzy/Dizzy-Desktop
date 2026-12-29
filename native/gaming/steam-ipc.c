// One SysV semaphore per key, scoped to this PRoot session's private /tmp.
// Steam's i386 bootstrap uses semget(key, 1, ...). Serialize changes with
// flock on independent file descriptions so a fork does not share locks.
extern int open(const char *,int,...),close(int),flock(int,int),unlink(const char *);
extern int snprintf(char *,__SIZE_TYPE__,const char *,...),usleep(unsigned),getpid(void);
extern int pread(int,void *,unsigned,long),pwrite(int,const void *,unsigned,long);
extern int *__errno_location(void);
#define fail(e) (*__errno_location()=(e),-1)
static int access_sem(int id,int flags,char *name){
    snprintf(name,48,"/tmp/dizzy-sem-%08x",(unsigned)id);
    return open(name,2|flags|02000000|0400000,0600);
}
int semget(int key,int count,int flags){
    if(count<0||count>1)return fail(22);
    int id=key&0x7fffffff;
    if(!key){id=getpid();flags|=03000;}
    char name[48];
    int fd=access_sem(id,((flags&01000)?0100:0)|((flags&02000)?0200:0),name);
    if(fd<0)return -1;
    close(fd);
    return id;
}
struct op {unsigned short n;short change,flags;};
static int transact(int id,int cmd,int arg,struct op *op){
    char name[48];
    int fd=access_sem(id,0,name);
    if(fd<0)return -1;
    if(flock(fd,2)<0){close(fd);return -1;}
    int v=0,result=0;
    if(pread(fd,&v,sizeof(v),0)<0) result=-1;
    else if(cmd==0) result=unlink(name);
    else if(cmd==12) result=v;
    else if(cmd==16||op){
        if(op && ((!op->change&&v)||v+op->change<0))result=fail(11);
        else {
            v=op?v+op->change:arg;
            if(v<0||v>32767) result=fail(34);
            else if(pwrite(fd,&v,sizeof(v),0)!=sizeof(v))result=-1;
        }
    }else result=fail(38);
    int err=*__errno_location();
    close(fd);
    *__errno_location()=err;
    return result;
}
int semctl(int id,int n,int cmd,int arg){
    return n?fail(22):transact(id,cmd&255,arg,0);
}
int semop(int id,struct op *ops,unsigned count){
    if(count!=1||ops->n)return fail(22);
    for(;;){
        int r=transact(id,-1,0,ops);
        if(r>=0||*__errno_location()!=11||(ops->flags&04000))return r;
        if(usleep(10000))return -1;
    }
}
