#!/usr/bin/env bash
# Fails if DJ Lab (src/debug) is in an APK. Usage: tools/check-no-lab.sh <apk>...
set -u
bad=0
for apk in "$@"; do
  [ -f "$apk" ] || { echo "MISSING  $apk"; bad=1; continue; }
  tmp=$(mktemp -d)
  unzip -q -o "$apk" 'classes*.dex' AndroidManifest.xml resources.arsc -d "$tmp"
  # The manifest may hold its text as UTF-16: drop the zero bytes before searching.
  hits=$(for f in "$tmp"/*; do tr -d '\000' < "$f" | grep -aoE 'com[./]autodj[./]lab|LabActivity|DJ Lab' | sort -u | sed "s|^|$(basename "$f"): |"; done)
  rm -r "$tmp"
  if [ -n "$hits" ]; then echo "LAB FOUND  $apk"; echo "$hits" | sed 's/^/    /'; bad=1; else echo "clean      $apk"; fi
done
exit $bad
