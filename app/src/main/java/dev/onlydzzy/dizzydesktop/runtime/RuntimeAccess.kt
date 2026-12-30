package dev.onlydzzy.dizzydesktop.runtime

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// Both displays use the same installation. A closed window can still own a
// process while Wayland is waiting for it to exit. Track that lifetime here.
internal class RuntimeAccess {
    private var clients = 0
    private val steamLinux = Mutex()
    private val operation = MutableStateFlow<String?>(null)
    val busy = operation.asStateFlow()

    suspend fun <T> client(args: List<String>? = null, action: suspend () -> T): T {
        synchronized(this) {
            check(operation.value == null) { "Дождитесь завершения операции с Debian" }
            clients++
        }
        try {
            // The window can be reopened while the previous PRoot is shutting
            // down. Keep the shared x86 HOME reserved through teardown and retries.
            return if (args == DesktopBackend.steamLinux) steamLinux.withLock { action() } else action()
        } finally {
            synchronized(this) { clients-- }
        }
    }

    suspend fun <T> exclusive(label: String, action: suspend () -> T): T {
        synchronized(this) {
            check(operation.value == null) { "Уже выполняется операция с Debian" }
            check(clients == 0) { "Дождитесь закрытия приложений Linux и повторите" }
            operation.value = label
        }
        try {
            return action()
        } finally {
            synchronized(this) { operation.value = null }
        }
    }
}

internal val runtimeAccess = RuntimeAccess()
