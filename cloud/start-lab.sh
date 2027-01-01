#!/usr/bin/env bash
# Temporary development-only origin. Run in a private Linux cloud computer, never as a public shared service.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
ROOT="$PWD"
mkdir -p .private/runtime dist
RUNTIME="$ROOT/.private/runtime"
case "$(uname -sm)" in
  "Linux x86_64")
    ARCH=x64
    NODE_SHA=e18f625c59096773a08eabc889e41a9b44a265478ca3ad36441b66f8216dde17
    CF_ARCH=amd64
    CF_SHA=758796d8fdea3c095a6899865e50a7a80b99d12d63a6e0e881ac14dcb1da51c2 ;;
  "Linux aarch64")
    ARCH=arm64
    NODE_SHA=1d72b6c0f94bed300f455af7a57c373b1b899cf6768c51176b336a200db5de31
    CF_ARCH=arm64
    CF_SHA=4dcab96c353485a9b7f3919c2762f2875560553469460c821a696b6f16e2d947 ;;
  *) echo "Only Linux x86_64 / aarch64. See the instructions for Windows." >&2; exit 2;;
esac
fetch_checked() {
  local url="$1" target="$2" digest="$3"
  if ! test -s "$target"; then
    curl --fail --silent --show-error --location --proto '=https' --proto-redir '=https' --max-time 180 --retry 2 "$url" -o "$target.part"
    printf '%s  %s\n' "$digest" "$target.part" | sha256sum --check --status
    mv -- "$target.part" "$target"
  fi
  printf '%s  %s\n' "$digest" "$target" | sha256sum --check
}
NODE_DIR=node-v24.24.0-linux-$ARCH
fetch_checked "https://nodejs.org/dist/v24.24.0/$NODE_DIR.tar.xz" "$RUNTIME/$NODE_DIR.tar.xz" "$NODE_SHA"
tar -xJf "$RUNTIME/$NODE_DIR.tar.xz" -C "$RUNTIME"
export PATH="$RUNTIME/$NODE_DIR/bin:$PATH"
export CLOUDFLARED_EXE="$RUNTIME/cloudflared-$CF_ARCH"
fetch_checked "https://github.com/cloudflare/cloudflared/releases/download/2026.12.2/cloudflared-linux-$CF_ARCH" "$CLOUDFLARED_EXE" "$CF_SHA"
chmod u+x "$CLOUDFLARED_EXE"
cd relay
npm ci --no-audit --no-fund --ignore-scripts
exec node public-test.mjs --cloud-lab "$@"
