#!/data/data/com.termux/files/usr/bin/bash
set -e
VERSION="$1"
NOTES="${2:-Release v$VERSION}"
TAG="v$VERSION"
APK_SRC="$HOME/storage/downloads/NextDNS-Portal-$TAG.apk"

if [ ! -f "$APK_SRC" ]; then
  echo "Error: Put NextDNS-Portal-$TAG.apk in your Downloads folder first!"
  exit 1
fi

cd "$HOME/storage/shared/NextDNS-Portal-Android"
git add .
if ! git diff --cached --quiet; then
  git commit -m "$TAG: $NOTES"
  git push
else
  git push
fi

gh release create "$TAG" "$APK_SRC" --title "$TAG" --notes "$NOTES"
echo "Published $TAG successfully!"
