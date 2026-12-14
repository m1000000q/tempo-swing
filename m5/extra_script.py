# After each build, also write firmware-merged.bin: bootloader + partitions + app in one file,
# to flash at address 0x0 from a browser (Espressif's web flasher) without any tool installed.
Import("env")

def merge(source, target, env):
    build = env.subst("$BUILD_DIR")
    images = []
    for offset, path in env.get("FLASH_EXTRA_IMAGES", []):
        images += [offset, env.subst(path)]
    images += [env.subst("$ESP32_APP_OFFSET") or "0x10000", f"{build}/firmware.bin"]
    cmd = " ".join(['"$PYTHONEXE"', '"$OBJCOPY"', "--chip esp32 merge_bin -o", f"{build}/firmware-merged.bin",
                    "--flash_mode dio --flash_size 8MB"] + [f'{images[i]} "{images[i + 1]}"' for i in range(0, len(images), 2)])
    env.Execute(env.subst(cmd))

env.AddPostAction("$BUILD_DIR/${PROGNAME}.bin", merge)
