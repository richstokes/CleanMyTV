#!/usr/bin/env bash
# The app's version is a hash of its source, so the installer can tell when the
# TV already has this exact build.
set -euo pipefail
cd "$(dirname "$0")"
find AndroidManifest.xml build.sh res src -type f ! -name .DS_Store | LC_ALL=C sort |
  xargs shasum | shasum | cut -c1-12
