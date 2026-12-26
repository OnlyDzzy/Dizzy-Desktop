package dev.onlydzzy.dizzydesktop.runtime

internal object DesktopBackend {
    val gameArgs = listOf("/tmp/dizzy-game")
    val x86GameArgs = listOf("/tmp/usr/bin/FEX", "/tmp/dizzy-game-x86")
    fun isGame(args: List<String>?) = args == gameArgs || args == x86GameArgs
    val support = listOf("xwayland", "xauth", "x11-utils", "matchbox-window-manager", "fonts-dejavu-core")
    fun needsX11(name: String): Boolean {
        val binary = name.substringAfterLast('/')
        return binary in setOf("gimp", "vlc", "libreoffice", "soffice", "telegram-desktop", "telegram", "thunderbird", "chromium", "keepassxc", "filezilla", "obs", "obs-studio", "transmission-gtk", "evince", "lowriter", "localc",
            "loimpress", "lobase", "lodraw", "lomath", "xwayland") ||
            binary.startsWith("gimp-") || binary.startsWith("libreoffice-")
    }
}
