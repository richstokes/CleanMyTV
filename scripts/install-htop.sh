#!/usr/bin/env bash
# Put htop on the TV, using Termux's Android build. Does nothing if it already works.
# Usage: scripts/install-htop.sh [-n]            install or repair
#        scripts/install-htop.sh [-n] --remove
# Then:  adb shell -t /data/local/tmp/htop
# To update, remove it and install again.
. "$(dirname "${BASH_SOURCE[0]}")/../lib/common.sh"
REPO=https://packages.termux.dev/apt/termux-main
BIN=/data/local/tmp/htop
FILES=/data/local/tmp/htop-files
if [ "${1:-}" = -n ]; then export DRY_RUN=1; shift; fi
case "${1:-}" in ''|--remove) ;; *) die "usage: $0 [-n] [--remove]" ;; esac
connect

version() { tv "$BIN --version 2>/dev/null" | grep '^htop ' || true; }

if [ "${1:-}" = --remove ]; then
  if [ -z "$(tv "ls -d $BIN $FILES 2>/dev/null")" ]; then log "ok  htop isn't installed"; exit; fi
  if [ "$DRY_RUN" = 1 ]; then log "would remove htop"; exit; fi
  tv rm -rf "$BIN" "$FILES"
  log "removed htop"
  exit
fi
if [ -n "$(version)" ]; then log "ok  $(version) is already installed"; exit; fi
if [ "$DRY_RUN" = 1 ]; then log "would install htop"; exit; fi

case "$(tv getprop ro.product.cpu.abi)" in
  armeabi*) arch=arm ;;
  arm64*) arch=aarch64 ;;
  *) die "no htop build for this TV's processor" ;;
esac
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
curl -fsS --max-time 60 "$REPO/dists/stable/main/binary-$arch/Packages" -o "$tmp/index" ||
  die "couldn't reach Termux"

# Termux drops old versions, so look up the current one and its checksum
field() { awk -v p="Package: $1" -v f="$2: " 'BEGIN{RS="";FS="\n"} $1==p{for(i=1;i<=NF;i++) if(index($i,f)==1) print substr($i,length(f)+1)}' "$tmp/index"; }
for p in htop ncurses libandroid-support; do
  path="$(field "$p" Filename)"
  sum="$(field "$p" SHA256)"
  [ -n "$path" ] && [ -n "$sum" ] || die "$p isn't in Termux's package list"
  curl -fsS --max-time 60 "$REPO/$(printf '%s' "$path" | sed 's/+/%2B/g')" -o "$tmp/$p.deb" ||
    die "couldn't download $p"
  printf '%s  %s\n' "$sum" "$tmp/$p.deb" | shasum -a 256 -c - >/dev/null || die "bad checksum for $p"
  mkdir "$tmp/$p"
  tar -xf "$tmp/$p.deb" -C "$tmp/$p"
  tar -xf "$tmp/$p"/data.tar.* -C "$tmp/$p"
done

# Termux's usual paths don't exist on the TV, so carry the libraries and terminal
# definitions along and point htop at them
usr=data/data/com.termux/files/usr
out="$tmp/htop-files"
mkdir -p "$out/lib" "$out/terminfo"
cp "$tmp/htop/$usr/bin/htop" "$out/"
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

tv rm -rf "$BIN" "$FILES"
adb -s "$TV" push "$out" "$FILES" >/dev/null </dev/null
adb -s "$TV" push "$tmp/run" "$BIN" >/dev/null </dev/null
tv chmod 755 "$BIN" "$FILES/htop"
[ -n "$(version)" ] || die "installed, but htop doesn't run on this TV"
log "installed $(version)"
log "run it with: adb shell -t $BIN"
