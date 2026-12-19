#!/bin/sh
set -eu
out="../platform-artifacts"
mkdir -p "$out"
base="$out/$1-$(git rev-parse --short HEAD)"
git archive --format=zip -o "$base.zip" HEAD
unzip -tq "$base.zip"
git bundle create "$base.bundle" main
git bundle verify "$base.bundle"
git rev-parse HEAD > "$base.commit"
