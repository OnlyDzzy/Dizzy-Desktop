// Only loaded into the translated x86-64 Wine process. PE sections on a
// noexec volume need a private copy before Wine can mark them read/execute.
typedef unsigned long usize;
extern int __mprotect(void *, usize, int);
extern int *__errno_location(void);
extern void *mmap(void *, usize, int, int, int, long);
extern int munmap(void *, usize);
extern void *memcpy(void *, const void *, usize);
enum { READ = 1, WRITE = 2, EXEC = 4, PRIVATE = 2, FIXED = 16, ANON = 32, ACCESS_DENIED = 13 };

int mprotect(void *base, usize size, int prot) {
    int result = __mprotect(base, size, prot);
    if (!result || prot != (READ | EXEC) || *__errno_location() != ACCESS_DENIED)
        return result;
    void *copy = mmap(0, size, READ | WRITE, PRIVATE | ANON, -1, 0);
    if (copy == (void *)-1) return -1;
    if (!__mprotect(base, size, READ)) {
        memcpy(copy, base, size);
        if (mmap(base, size, READ | WRITE, PRIVATE | ANON | FIXED, -1, 0) == base) {
            memcpy(base, copy, size);
            result = __mprotect(base, size, prot);
        }
    }
    munmap(copy, size);
    return result;
}
