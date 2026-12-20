#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/.."
mkdir -p out/test
: "${KXML:?Set KXML to the absolute path of kxml2-2.3.0.jar}"
javac -cp "$KXML" -d out/test app/src/main/java/in/picswipe/studio/{Office,DocStore,Legacy}.java tests/FileTest.java
java -cp "out/test:$KXML" in.picswipe.studio.FileTest
