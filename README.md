# SparkleeCore

One Gradle monorepo, one core jar that runs on **Paper and Folia**.

| Module | What it is |
| --- | --- |
| `sparklee-api` | The extension API: scheduler facade (global / region / entity / async), extension entry point, manifest format. |
| `sparklee-core` | The Bukkit plugin: platform detection, the scheduler facade implementation, and the jar extension loader. |
| `extensions/probe` | Example extension proving all four scheduler modes plus an async teleport. |

Java 25, Paper API 26.1+ (`compileOnly` - the server provides it at runtime).

## Build

```bash
./gradlew build
```

Outputs:

- `sparklee-core/build/libs/SparkleeCore-0.1.0.jar` - the plugin jar (API classes included).
- `extensions/probe/build/libs/probe-0.1.0.jar` - the probe extension jar.

A JDK 25 is required; the foojay resolver in `settings.gradle.kts` downloads
one automatically when none is installed.

## Run

1. Drop `SparkleeCore-*.jar` into the server's `plugins/` folder.
2. Drop extension jars into `plugins/SparkleeCore/extensions/`
   (the folder is created on first start; the probe jar goes here).
3. Start the server - the same jars work on Paper and on Folia.
4. Run `/sparklee status` (console or in game) for platform, Minecraft and
   Java versions, and every extension's state.

## Writing an extension

An extension is a plain jar - **not** a Bukkit plugin. It needs a
`sparklee-extension.properties` manifest at the jar root:

```properties
id=probe
version=0.1.0
api-version=1.0
main=dev.sparklee.extensions.probe.ProbeExtension
depends=
```

- `id` - lowercase letters, digits, `-`, `_`; unique per server.
- `version` - your extension version.
- `api-version` - Sparklee API you target (must match major 1 and not be
  newer than the core's).
- `main` - fully qualified class implementing `dev.sparklee.api.extension.SparkleeExtension`
  with a public no-argument constructor.
- `depends` - optional comma-separated ids that must load first.

Compile against `sparklee-api` as `compileOnly` and do not bundle it: each
extension jar gets its own classloader parented to the API inside the core
jar, so classes are shared with the core but never with other extensions.
`depends` only orders loading; it does not share classes between extensions.

A broken jar (bad manifest, missing class, crash on enable) disables only
itself and whatever depends on it - check `/sparklee status` for the reason.

Threading rule of thumb: touch server-wide state in global tasks, a location
in its region task, an entity in its entity task, and blocking work (files,
databases) in async tasks. See `SparkleeScheduler` in `sparklee-api`.

## Slice 1 scope

Walking skeleton only: platform detection, scheduler facade, jar extension
loader, probe extension, `/sparklee status`. No economy / auction house /
PlaceholderAPI / Vault adapters and no NMS in this slice.
