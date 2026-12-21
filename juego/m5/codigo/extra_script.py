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

# Also leave a copy for the game's site (putt-juego.vercel.app/m5/): the latest one and one with its version,
# so the newest firmware can always be downloaded from there.
import os, re, shutil

def publish(source, target, env):
    build = env.subst("$BUILD_DIR"); root = env.subst("$PROJECT_DIR")
    fw = re.search(r'FW = "([^"]+)"', open(os.path.join(root, "src", "main.cpp")).read()).group(1)
    out = os.path.join(root, "..", "juego", "m5")
    os.makedirs(out, exist_ok=True)
    for name in ("golf-putt-m5.bin", f"golf-putt-m5-{fw}.bin"):
        shutil.copyfile(f"{build}/firmware-merged.bin", os.path.join(out, name))
    with open(os.path.join(out, "version.txt"), "w") as f: f.write(fw + "\n")
    # the source too: the whole m5 folder (without the build) as a zip, and each file to read online
    import zipfile
    files = []
    for d, dirs, names in os.walk(root):
        dirs[:] = sorted(x for x in dirs if not x.startswith("."))
        files += [os.path.relpath(os.path.join(d, n), root) for n in sorted(names)]
    src = os.path.join(out, "codigo"); shutil.rmtree(src, ignore_errors=True)
    with zipfile.ZipFile(os.path.join(out, "golf-putt-m5-codigo.zip"), "w", zipfile.ZIP_DEFLATED) as z:
        for r in files:
            z.write(os.path.join(root, r), os.path.join("m5", r))
            os.makedirs(os.path.dirname(os.path.join(src, r)), exist_ok=True)
            shutil.copyfile(os.path.join(root, r), os.path.join(src, r))
    with open(os.path.join(out, "codigo.txt"), "w") as f: f.write("\n".join(files) + "\n")

env.AddPostAction("$BUILD_DIR/${PROGNAME}.bin", publish)
