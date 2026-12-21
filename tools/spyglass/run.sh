#!/bin/sh
# Writes Luminary's server command tree for Spyglass to docs/spyglass/commands.json, in the format
# of Minecraft's reports/commands.json. Run it from the repository root after a build, once the
# node's dev client has been run at least once (see below):
#
#   sh tools/spyglass/run.sh [version node] [--with-client]
#
# It reads the node's built classes and its dev run classpath from
# versions/<node>/build/loom-cache/argFiles/runClient. Loom writes that file when the node's dev
# client runs (runClient, or an IDE run configuration that runs it), not during a build. It then
# builds a command dispatcher and calls Luminary's command registration. The game is not started.
# The node defaults to 1.21.1-fabric; the tree is the same on every version.
# /luminarypack runs on the player's own game, so a function can't use it and it is left out.
# --with-client adds it anyway.
set -e
NODE="${1:-1.21.1-fabric}"
EXTRA="--server-only"
if [ "$NODE" = "--with-client" ]; then NODE=1.21.1-fabric; EXTRA=""; fi
if [ "$2" = "--with-client" ]; then EXTRA=""; fi
REPO="$(pwd)"
OUT="$REPO/docs/spyglass/commands.json"
ARGS="$REPO/versions/$NODE/build/loom-cache/argFiles/runClient"
if [ ! -f "$ARGS" ]; then
  echo "No $ARGS. Loom writes it when the node's dev client runs; run that once, then try again." >&2
  exit 1
fi
if [ ! -d "$REPO/versions/$NODE/build/classes/java/main/net/luminary/command" ]; then
  echo "No built classes under versions/$NODE/build/classes. Build that node first." >&2
  exit 1
fi
# Line 2 of the arg file is the classpath, Windows style (;-separated), with the node's classes first.
CP="$(sed -n 2p "$ARGS" | tr -d '\r')"
WORK="$REPO/build/spyglass"
mkdir -p "$WORK/classes"
SEP=";"
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) CLASSES="$(cygpath -w "$WORK/classes")"; SRC="$(cygpath -w "$REPO/tools/spyglass/LuminaryCommandsReport.java")"; OUTW="$(cygpath -w "$OUT")" ;;
  *) SEP=":"; CLASSES="$WORK/classes"; SRC="$REPO/tools/spyglass/LuminaryCommandsReport.java"; OUTW="$OUT"; CP="$(echo "$CP" | tr ';' ':')" ;;
esac
# Run from the work folder: the game's classes may create a logs folder where they run.
cd "$WORK"
javac -nowarn -proc:none -d "$CLASSES" -cp "$CP" "$SRC"
java -cp "$CLASSES$SEP$CP" LuminaryCommandsReport "$OUTW" $EXTRA
