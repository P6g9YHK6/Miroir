# Hello: a plugin to start from

The smallest Miroir plugin: a video mod that writes "Hello" at the top left. Copy this folder to `plugins/<name>`, add the name to `gradle.ext.plugins` in `settings.gradle`, and change the ids.

## Parts

- `plugin.json`: `pluginId` (reverse domain), `name`, `versionCode`, `versionName`, `apiVersion` (the `Plugin.API_MAJOR.API_MINOR` it's built for), `author`, `entryClass`.
- The entry class implements `com.miroir.core.Plugin` and returns its modules. They're the same kinds the app's own are made of (`VideoMod`, `AudioMod`, `Push`, `Muxer`...) and load the same way, so a plugin's mod sits in a composer's chain like any other.
- Words come from the app's resources by name, `context.text("plugin_hello_name")`, so they're in every language the app speaks. A new plugin's words go in `app/src/full/res/values*/strings_plugins.xml`, named `plugin_<name>_*`.

## Drawing

A `VideoStep` that `draws()` gets an `Overlay` each frame:

- `image(owner, bitmap, fresh, x, y)` puts a picture over it (Hello does).
- `effect(effect, x, y, w, h)` runs a GLSL ES 2.0 fragment shader over an area of what's drawn so far: the way to write a picture effect. The shader reads `uPicture` at `vUv` and gets the area's size in `uSize`; its own uniforms are set on the `Effect` by name, and `scale(0.25f)` runs it on a smaller copy (cheap for a blur). See `plugins/pixelate`. When it returns false the effect didn't run: the app covers the area black, and a step that hides something should do the same where there are no effects at all.

Areas are in the picture's pixels from the top left, `width()` by `height()`; the app turns and mirrors them with the picture.

## Building and signing

`./gradlew :plugins:<name>:pack` builds `build/miroir/<pluginId>.miroir` (classes, dex, plugin.json). `:pluginhost:testRepo` signs every plugin with the throwaway `plugins/test-key.txt` into a test repository the unit tests install from. A real repository is made the same way with `plugins/tool` and a key kept off the repository.

## The official repository

CI (`.github/workflows/plugins.yml`) packs and signs every plugin on each push to main and puts them with `index.json` on the `plugins` release, where the app reads it. It's skipped until the key exists. Once, by hand:

```bash
./gradlew :plugins:tool:genkey -PkeyFile=$HOME/miroir-plugin-key.txt   # prints the public key
gh secret set MIROIR_PLUGIN_KEY < $HOME/miroir-plugin-key.txt
```

Then put the printed public key in `Plugins.OFFICIAL_KEY` (pluginhost): the app installs nothing from the official repository signed with another. Keep the key file safe and off the repository: a new key means every installed official plugin must be uninstalled first.
