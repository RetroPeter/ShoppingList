#!/bin/sh
# Collects everything the server needs at runtime into /rootfs for the
# scratch image: the Python interpreter, its standard library, the installed
# packages, the app, and exactly the shared libraries all of them link
# against. No shell, no package manager, no other binaries end up in it.
# Runs in the build stage (python:3.12-slim) after "pip install".
set -eu

PY=python3.12
R=/rootfs
mkdir -p "$R/usr/local/bin" "$R/usr/local/lib" "$R/etc" "$R/data" "$R/tmp"

# Interpreter (+ the python/python3 symlinks), libpython, stdlib and
# site-packages.
cp -a /usr/local/bin/python /usr/local/bin/python3 /usr/local/bin/$PY "$R/usr/local/bin/"
cp -a /usr/local/lib/lib$PY.so* "$R/usr/local/lib/"
cp -a /usr/local/lib/$PY "$R/usr/local/lib/"

# Never needed by the server; pip in particular must not be in the image.
cd "$R/usr/local/lib/$PY"
rm -rf ensurepip idlelib tkinter turtledemo lib2to3 pydoc_data \
    site-packages/pip site-packages/pip-*
find . -depth -type d \( -name test -o -name tests -o -name idle_test -o -name __pycache__ \) \
    -exec rm -rf {} +
cd /

# Shared libraries of every ELF file in the tree (interpreter, lib-dynload
# modules such as _sqlite3, compiled wheels such as uvloop), flattened into
# /usr/local/lib (found via LD_LIBRARY_PATH, so no ld.so.cache is needed).
# The dynamic loader itself stays at the absolute path the binaries name.
find "$R" -type f \( -name '*.so' -o -name '*.so.*' -o -path "$R/usr/local/bin/*" \) |
    while read -r f; do ldd "$f" 2>/dev/null || true; done |
    grep -o '/[^ ]*' | sort -u |
    while read -r lib; do
        case "$lib" in
            "$R"/*) ;;
            */ld-linux*) mkdir -p "$R$(dirname "$lib")"; cp -L "$lib" "$R$lib" ;;
            *) cp -L "$lib" "$R/usr/local/lib/" ;;
        esac
    done

# Bytecode now: the image filesystem is read-only at runtime.
$PY -m compileall -q -j0 -s "$R" -p / "$R/usr/local/lib/$PY" "$R/srv/app"

# User and group for the unprivileged server process (id 65532, the usual
# "nonroot" of distroless images). No password, no login shell.
echo "nonroot:x:65532:65532:nonroot:/tmp:/sbin/nologin" > "$R/etc/passwd"
echo "nonroot:x:65532:" > "$R/etc/group"
chown 65532:65532 "$R/data" "$R/tmp"
chmod 0700 "$R/data"
chmod 1777 "$R/tmp"
