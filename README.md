# TrodLine

A walking library for Minecraft 1.21.1 mods (NeoForge, Java 21). It finds a way and leads any living entity along it with a player's keys. By itself it adds nothing to the game.

**Setup, every parameter and every error: [docs/API.md](docs/API.md).**

## What it does

- Runs, turns diagonally, takes steps, slabs and drops.
- Jumps onto ledges and across gaps, with several jump strengths if the body has them.
- Climbs ladders, swims, copes with currents, opens doors, gates and wooden trapdoors.
- Leads bodies of any size: up to one block wide and up to 32 blocks tall, with a low posture for tight passages.
- Walks on walls and ceilings, if you allow it.
- Goes slower when it crouches or climbs, by shares you set, and changes its speed on the run.
- Finds a new way on the move when blocks or the target change.
- Refuses with a reason code when there is no way.

It never places or breaks blocks.

## Use it in your mod

Download `trodline-0.2.0.jar` from the [releases](https://github.com/Lito130965/TrodLine/releases) or build it yourself, then follow [the guide](docs/API.md#1-setup). It has a complete mob you can copy.

## Build

JDK 21 is needed. Gradle is not: the wrapper downloads the right version.

```sh
./gradlew jar                 # build/libs/trodline-0.2.0.jar
./gradlew runGameTestServer   # the tests, in a real game server
```

On Windows use `gradlew` instead of `./gradlew`.

To run only some tests, name their classes: `./gradlew runGameTestServer -Ptests=DoorTests,LadderTests`.

## Layout

| What | Where |
|---|---|
| Source code | `src/main` |
| Game tests | `src/test` |
| API guide | `docs/API.md` |

## License

[MIT](LICENSE)
