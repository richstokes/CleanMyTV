#!/usr/bin/env bash
# Put htop and curl on the TV, using Termux's Android builds. Skips what already works.
# Usage: scripts/install-tools.sh [-n] [htop|curl]            install or repair
#        scripts/install-tools.sh [-n] --remove [htop|curl]
# Then:  adb shell -t /data/local/tmp/htop
#        adb shell /data/local/tmp/curl https://example.com
# To update one, remove it and install again.
. "$(dirname "${BASH_SOURCE[0]}")/../lib/common.sh"
REPO=https://packages.termux.dev/apt/termux-main
remove=""
tool=""
for arg in "$@"; do
  case "$arg" in
    -n) export DRY_RUN=1 ;;
    --remove) remove=--remove ;;
    htop|curl) tool="$arg" ;;
    *) die "usage: $0 [-n] [--remove] [htop|curl]" ;;
  esac
done
if [ -z "$tool" ]; then
  # One at a time, so one failing doesn't stop the other
  rc=0
  for tool in htop curl; do "$0" $remove "$tool" || rc=1; done
  exit "$rc"
fi
connect

BIN=/data/local/tmp/$tool
FILES=/data/local/tmp/$tool-files
version() { tv "$BIN --version 2>/dev/null" | sed -n "s/^\($tool [0-9.]*\).*/\1/p" | head -1; }

if [ -n "$remove" ]; then
  if [ -z "$(tv "ls -d $BIN $FILES 2>/dev/null")" ]; then log "ok  $tool isn't installed"; exit; fi
  if [ "$DRY_RUN" = 1 ]; then log "would remove $tool"; exit; fi
  tv rm -rf "$BIN" "$FILES"
  log "removed $tool"
  exit
fi
if [ -n "$(version)" ]; then log "ok  $(version) is already installed"; exit; fi
if [ "$DRY_RUN" = 1 ]; then log "would install $tool"; exit; fi

case "$(tv getprop ro.product.cpu.abi)" in
  armeabi*) arch=arm ;;
  arm64*) arch=aarch64 ;;
  *) die "no $tool build for this TV's processor" ;;
esac
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
curl -fsS --max-time 60 "$REPO/dists/stable/main/binary-$arch/Packages" -o "$tmp/index" ||
  die "couldn't reach Termux"

# Termux drops old versions, so look up the newest one and its checksum
field() { awk -v p="Package: $1" -v f="$2: " 'BEGIN{RS="";FS="\n"} !done && $1==p{for(i=1;i<=NF;i++) if(index($i,f)==1) print substr($i,length(f)+1); done=1}' "$tmp/index"; }
fetch() {
  local p file sum
  for p in "$@"; do
    file="$(field "$p" Filename)"
    sum="$(field "$p" SHA256)"
    [ -n "$file" ] && [ -n "$sum" ] || die "$p isn't in Termux's package list"
    curl -fsS --max-time 60 "$REPO/$(printf '%s' "$file" | sed 's/+/%2B/g')" -o "$tmp/$p.deb" ||
      die "couldn't download $p"
    printf '%s  %s\n' "$sum" "$tmp/$p.deb" | shasum -a 256 -c - >/dev/null || die "bad checksum for $p"
    mkdir "$tmp/$p"
    tar -xf "$tmp/$p.deb" -C "$tmp/$p"
    tar -xf "$tmp/$p"/data.tar.* -C "$tmp/$p"
  done
}

# Termux's usual paths don't exist on the TV, so carry everything the tool needs
# along and point it there
usr=data/data/com.termux/files/usr
out="$tmp/$tool-files"
mkdir -p "$out/lib"

if [ "$tool" = htop ]; then
  fetch htop ncurses libandroid-support
  cp -L "$tmp/ncurses/$usr/lib/libncursesw.so.6" "$tmp/libandroid-support/$usr/lib/libandroid-support.so" "$out/lib/"
  for t in x/xterm x/xterm-256color s/screen s/screen-256color t/tmux t/tmux-256color v/vt100; do
    [ -e "$tmp/ncurses/$usr/share/terminfo/$t" ] || continue
    mkdir -p "$out/terminfo/${t%/*}"
    cp -L "$tmp/ncurses/$usr/share/terminfo/$t" "$out/terminfo/$t"
  done
  cat > "$tmp/run" <<'EOF'
#!/system/bin/sh
D=/data/local/tmp/htop-files
export LD_LIBRARY_PATH=$D/lib TERMINFO=$D/terminfo HOME=$D HTOPRC=$D/htoprc
[ -e "$TERMINFO/$(echo "$TERM" | cut -c1)/$TERM" ] || export TERM=xterm-256color
exec $D/htop "$@"
EOF
else
  libs="libcurl openssl zlib zstd libnghttp2 libnghttp3 libngtcp2 libssh2"
  # shellcheck disable=SC2086
  fetch curl ca-certificates $libs
  for p in $libs; do
    for f in "$tmp/$p/$usr"/lib/*.so "$tmp/$p/$usr"/lib/*.so.[0-9]; do
      # Unversioned links are only for compiling
      if [ ! -e "$f" ] || { [ -L "$f" ] && [ "${f%.so}" != "$f" ]; }; then continue; fi
      cp -L "$f" "$out/lib/"
    done
  done
  cp "$tmp/ca-certificates/$usr/etc/tls/cert.pem" "$out/"
  cat > "$tmp/run" <<'EOF'
#!/system/bin/sh
D=/data/local/tmp/curl-files
export LD_LIBRARY_PATH=$D/lib CURL_CA_BUNDLE=$D/cert.pem
exec $D/curl "$@"
EOF
fi
cp "$tmp/$tool/$usr/bin/$tool" "$out/"

tv rm -rf "$BIN" "$FILES"
adb -s "$TV" push "$out" "$FILES" >/dev/null 2>&1 </dev/null || die "couldn't copy $tool to the TV"
adb -s "$TV" push "$tmp/run" "$BIN" >/dev/null 2>&1 </dev/null || die "couldn't copy $tool to the TV"
tv chmod 755 "$BIN" "$FILES/$tool"
[ -n "$(version)" ] || die "copied $tool over, but it doesn't run on this TV"
log "installed $(version) as $BIN"
