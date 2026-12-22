#include <string.h>
void *rep_memset_explicit(void *s,int c,size_t n){void *p=memset(s,c,n); __asm__ volatile(""::"r"(s):"memory"); return p;}
