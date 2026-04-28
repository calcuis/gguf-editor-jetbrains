# GGUF Editor JetBrains Plugin

A JetBrains IDE port of the `gguf-editor` VS Code extension.

![screenshot](https://raw.githubusercontent.com/calcuis/gguf-editor-jetbrains/master/demo.gif)

## Features

- Open `.gguf` files from the Project View context menu.
- Inspect metadata and tensor information.
- Search metadata keys, values, tensor names, tensor shapes, and precision types.
- Edit metadata values and tensor names.
- Hide tensor rows in the current view.
- Delete tensor rows from the saved GGUF header.
- Save changes to a new `.gguf` file while preserving the original tensor data.
- Configure the maximum number of displayed metadata array elements in Settings → Tools → GGUF Editor.

## Build

```bash
./gradlew buildPlugin
```

The plugin ZIP is produced under `build/distributions`.

## Reference
https://github.com/mochiyaki/gguf-editor
