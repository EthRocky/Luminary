# Checking functions with Spyglass

Spyglass, the datapack language server, can learn Luminary's commands, so that functions using
them are checked and completed like the game's own.

## The command file

The command tree is in this repository at `docs/spyglass/commands.json`, in the format of
Minecraft's `reports/commands.json`. It holds `/luminary` only. `/luminarypack` runs on the
player's own game, so a function can't use it, and it is left out.

The game also takes `light fadeOrigin`, the older spelling of `light fadeorigin`, so functions
written for it still load. The file lists only `fadeorigin`: two keys that differ only by case
are refused by JSON readers that ignore case. The script leaves out any such older spelling, and
stops if two command words differ only by case and neither is in lowercase.

## Writing the file again

From the repository root:

```sh
sh tools/spyglass/run.sh [node]
```

This writes `docs/spyglass/commands.json` again from a built Fabric node, without starting the
game. The node is `1.21.1-fabric` unless another is named; the tree is the same on every version.
Add `--with-client` to put `/luminarypack` in the file as well.

The script needs two things from the node:

- its built classes, so build the node first;
- its classpath, which it takes from `versions/<node>/build/loom-cache/argFiles/runClient`. A
  build does not write that file: Loom writes it when the node's dev client runs. So the node needs
  one run of its `runClient`, from Gradle or from an IDE run configuration that runs it, before
  the script works.

Until both are there, the script stops and names what is missing.

## Using it in a datapack project

Copy the file into your datapack project as `luminary-commands.json` and add this to the
project's `spyglass.json`:

```json
{
  "env": {
    "mcmetaSummaryOverrides": {
      "commands": {
        "path": "luminary-commands.json",
        "replace": false
      }
    }
  }
}
```

`"replace": false` adds Luminary's commands to the game's command tree rather than replacing it.

Spyglass reads the path as written. A relative path is taken from the folder the language server
runs in, which in VS Code is the folder you opened. An absolute path, or a `file:///` address,
works from anywhere.

The file matches the Luminary version it was built from, so write it again and copy it again after
updating Luminary.
