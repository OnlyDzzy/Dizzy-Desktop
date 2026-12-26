.global _start
.text
_start:
    mov $6, %eax
    imul $7, %eax
    cmp $42, %eax
    jne fail
    mov $1, %eax
    mov $1, %edi
    lea message(%rip), %rsi
    mov $(end-message), %edx
    syscall
    xor %edi, %edi
    jmp done
fail:
    mov $1, %edi
done:
    mov $60, %eax
    syscall
message:
    .ascii "DIZZY_X86_64_OK\n"
end:
