#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/.."
mkdir -p out/test
javac -d out/test app/src/main/java/in/picswipe/studio/Deck.java tests/DeckTest.java
java -cp out/test in.picswipe.studio.DeckTest
