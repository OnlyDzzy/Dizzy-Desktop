#!/bin/dash
# Sourced only inside the probe or the selected client, never Xwayland or its WM.
driver=/opt/gpu/usr/lib/aarch64-linux-gnu
unset LIBGL_ALWAYS_SOFTWARE LIBGL_KOPPER_DISABLE GALLIUM_DRIVER
case "$DIZZY_X11_DRIVER" in
    turnip) icd=freedreno_icd.aarch64.json ;;
    software) icd=lvp_icd.json; export LP_NUM_THREADS=2 LIBGL_ALWAYS_SOFTWARE=true ;;
    *) exit 2 ;;
esac
export VK_DRIVER_FILES="$driver/$icd" VK_ICD_FILENAMES="$driver/$icd"
# This rootful Xwayland has no DRI3. Present through X11 while Vulkan still
# renders on the selected ICD. Never advertise this as zero-copy.
export MESA_VK_WSI_DEBUG=sw MESA_VK_WSI_PRESENT_MODE=immediate
export MESA_SHADER_CACHE_DIR=/tmp/mesa MESA_SHADER_CACHE_MAX_SIZE=32M
if [ "$DIZZY_X11_ABI" = x64 ]; then
    # FEX's native loader and the guest loader each skip the other ELF class.
    export FEX_THUNKHOSTLIBS=/tmp/usr/lib/aarch64-linux-gnu/fex-emu/HostThunks
    export LD_LIBRARY_PATH="/tmp/guest-vk:$driver${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
else
    export LD_LIBRARY_PATH="$driver${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
    export __EGL_VENDOR_LIBRARY_FILENAMES=/opt/gpu/usr/share/glvnd/egl_vendor.d/50_mesa.json
    export LIBGL_DRIVERS_PATH="$driver/dri" MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink
    export LIBGL_KOPPER_DRI2=true
    unset QT_OPENGL QT_QUICK_BACKEND QSG_RHI_BACKEND
    # Prefer the same X11 EGL path verified by the window probe.
    export QT_XCB_GL_INTEGRATION=xcb_egl
fi
