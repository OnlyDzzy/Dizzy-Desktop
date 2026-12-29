package dev.onlydzzy.dizzydesktop.runtime

internal object DesktopBackend {
    val protonRunner = listOf("/tmp/usr/bin/FEX", "/tmp/guest/usr/bin/python3.13")
    fun isProton(args: List<String>?) = args != null && args.size == 5 && args.take(2) == protonRunner && args[3] == "run"
    val steamArm = listOf("/tmp/steam-arm.sh")
    fun isSteam(args: List<String>?) = args == steamLinux || args == steamArm
    val steamLinux = listOf("/tmp/usr/bin/FEX", "/home/dizzy/.local/share/Steam/ubuntu12_32/steam")
    const val wineName = "Блокнот · Wine x86-64"
    val wineArgs = listOf("/tmp/usr/bin/FEX", "/usr/lib/wine/wine64", "notepad.exe")
    const val orbitName = "Star Catch · Windows DXVK"
    val orbitArgs = wineArgs.take(2) + "/tmp/star.exe"
    fun isWine(args: List<String>?) = args == wineArgs || args == orbitArgs ||
        (args != null && args.size == 3 && args.take(2) == wineArgs.take(2) && args.last().startsWith(WINE_HOME))
    val gameArgs = listOf("/tmp/dizzy-game")
    val x86GameArgs = listOf("/tmp/usr/bin/FEX", "/tmp/dizzy-game-x86")
    const val benchmarkName = "FEX vs Box64"
    val boxGameArgs = listOf("/tmp/usr/bin/box64", x86GameArgs.last())
    const val wevName = "wev · Ввод x86-64"
    private const val guestLib = "/tmp/guest/usr/lib/x86_64-linux-gnu"
    val wevArgs = listOf("/tmp/usr/bin/FEX", "$guestLib/ld-linux-x86-64.so.2",
        "--library-path", guestLib, "--preload", "/tmp/guest/usr/libexec/coreutils/libstdbuf.so",
        "/tmp/guest/usr/bin/wev", "-f", "wl_pointer", "-f", "wl_touch")
    fun shellControls(args: List<String>?) = isGame(args) || args == wevArgs || isSteam(args) || isProton(args)
    fun isGame(args: List<String>?) = args == gameArgs || args == x86GameArgs || args == boxGameArgs
    val support = listOf("xwayland", "xauth", "x11-utils", "matchbox-window-manager", "fonts-dejavu-core")
    fun needsX11(name: String): Boolean {
        val binary = name.substringAfterLast('/')
        return binary in setOf("gimp", "vlc", "libreoffice", "soffice", "telegram-desktop", "telegram", "thunderbird", "chromium", "keepassxc", "filezilla", "obs", "obs-studio", "transmission-gtk", "evince", "lowriter", "localc",
            "loimpress", "lobase", "lodraw", "lomath", "xwayland") ||
            binary.startsWith("gimp-") || binary.startsWith("libreoffice-")
    }
}
