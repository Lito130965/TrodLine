# TrodLine: setup and API

Version 0.2.0, Minecraft 1.21.1, NeoForge 21.1.200 or newer, Java 21. Package `io.github.lito130965.trodline`, mod id `trodline`.

TrodLine finds a way and leads a living entity along it with a player's keys: running, jumps, ladders, water, doors and, if you allow it, walls and ceilings.

| TrodLine decides | Your mod decides |
|---|---|
| Whether there is a way, and which one | Where to go and when |
| Which keys to hold on this tick | Whom the body sees and chases |
| When the way is broken and how to get around | What to do after a refusal |
| How much height there is | Which posture to take, animation |

TrodLine does not place or break blocks. With no way there, it returns a refusal with a reason.

## 1. Setup

1. Put `trodline-0.2.0.jar` into the `libs` folder of your mod. To build it yourself, run `./gradlew jar`; the file appears in `build/libs`.
2. In `build.gradle`:

```groovy
dependencies {
    implementation files('libs/trodline-0.2.0.jar')
}
```

3. In `src/main/resources/META-INF/neoforge.mods.toml` (put your mod id in place of `yourmod`):

```toml
[[dependencies.yourmod]]
    modId="trodline"
    type="required"
    versionRange="[0.2.0,)"
    ordering="AFTER"
    side="BOTH"
```

The player needs both files in the `mods` folder: your mod and TrodLine.

## 2. A complete example

A whole mob. To make it walk, call `send(place)`.

```java
package com.example;

import io.github.lito130965.trodline.Body;
import io.github.lito130965.trodline.Input;
import io.github.lito130965.trodline.KeysMoveControl;
import io.github.lito130965.trodline.MovementProfile;
import io.github.lito130965.trodline.Navigator;
import io.github.lito130965.trodline.Physics;
import io.github.lito130965.trodline.World;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public class Courier extends PathfinderMob implements Body {
    /** The same size as in the EntityType of this mob. */
    private static final MovementProfile PROFILE = MovementProfile.PLAYER.sized(0.6F, 1.8F).running(0.25).usingRoads(false);

    private final World world;
    private Input keys;
    private Navigator.Request search;
    private Navigator way;

    public Courier(EntityType<? extends Courier> type, Level level) {
        super(type, level);
        world = new World(level, PROFILE);
        moveControl = new KeysMoveControl(this, () -> keys, PROFILE);
    }

    /** Send it to a place. On the run the target changes without a stop. */
    public void send(BlockPos place) {
        if (way != null && way.aim(this, place)) {
            return;
        }
        way = null;
        drive(null);
        search = new Navigator.Request(world, this, place, null, true);
    }

    /** How the walk ended. */
    private void ended(Navigator.Outcome outcome) {
        switch (outcome.reason()) {
            case ARRIVED -> { }
            default -> System.out.println(outcome.reason() + ": " + outcome.message());
        }
    }

    @Override
    protected void customServerAiStep() {
        if (search != null) {
            Navigator.Start start = search.tick();
            if (start == null) {
                return;
            }
            search = null;
            way = start.navigator();
            if (way == null) {
                ended(start.refused());
            }
        }
        if (way != null) {
            Navigator.Outcome outcome = way.tick(this);
            if (outcome != null) {
                way = null;
                ended(outcome);
            }
        }
    }

    // Body

    @Override
    public LivingEntity entity() {
        return this;
    }

    @Override
    public void drive(Input keys) {
        this.keys = keys;
    }

    @Override
    public Input keys() {
        return keys;
    }

    @Override
    public void press(BlockHitResult hit) {
        var pos = hit.getBlockPos();
        var state = level().getBlockState(pos);
        if (state.getBlock() instanceof DoorBlock door) {
            door.setOpen(this, level(), state, pos, !door.isOpen(state));
        } else if (state.hasProperty(BlockStateProperties.OPEN)) {
            level().setBlockAndUpdate(pos, state.cycle(BlockStateProperties.OPEN));
        }
    }

    // So that the body moves the way the forecast sees it

    @Override
    protected float getFlyingSpeed() {
        return keys == null ? PROFILE.airSpeed(isSprinting()) : keys.airSpeed(PROFILE);
    }

    @Override
    protected Vec3 maybeBackOffFromEdge(Vec3 motion, MoverType mover) {
        return keys != null && keys.sneak() && onGround() ? Physics.backOffEdge(getBoundingBox(), motion, world) : motion;
    }
}
```

## 3. Order of calls

```
Request.tick()  every tick ── null ──> still searching, the body stands
      │
      ├─ Start.refused()   != null ──> refused, the reason is in Outcome
      └─ Start.navigator() != null ──> there is a way
                 │
         Navigator.tick(body) every tick ── null ──> walking
                 └─ Outcome ──> arrived or failed
```

- Call everything on the server thread, once a tick, before `moveControl`. For a mob that is `customServerAiStep`.
- One `Request` is one search, one `Navigator` is one walk of one body. Do not use them again after they answer.
- Create one `World` per body and keep it: it looks at blocks with the eyes of its profile.
- The mob must have no movement goals (`Goal`) of its own and no `getNavigation().moveTo` at that time: they fight for the same keys.
- To stop a walk, stop calling `tick`, drop the `Navigator` and call `drive(null)`.

## 4. Input

### 4.1. `Body`: the body, implemented by you

| Method | When it is called | What it must do |
|---|---|---|
| `LivingEntity entity()` | All the time | Return the entity itself. The engine reads its place, speed and footing. Never `null` |
| `void drive(Input keys)` | Every tick of a walk | Remember the keys until the next call. `null` means let go: the walk is over |
| `Input keys()` | Every tick | Return what came in the last `drive`, `null` included |
| `void press(BlockHitResult hit)` | At a shut door, gate or wooden trapdoor. Never with `openingDoors(false)` | Toggle that block at once. If it does not toggle, the engine tries again and then counts the move as failed |

### 4.2. `new World(level, profile)`

| Parameter | Type | Meaning |
|---|---|---|
| `level` | `Level` | The level the body is in. Create a new `World` when it changes dimension |
| `profile` | `MovementProfile` | Who walks. A player if left out |

### 4.3. `MovementProfile`: what kind of body

Start from `MovementProfile.PLAYER` and change what is different. Every call returns a new profile.

| Call | Parameter | Units and limits | Player |
|---|---|---|---|
| `sized(width, height)` | `width` | Width in blocks, above 0 and up to 1. Doors let through a body up to 0.8 wide | 0.6 |
| | `height` | Height in blocks, up to 32 | 1.8 |
| `sized(width, height, minHeight)` | `minHeight` | The lowest height, if the body can crouch. From 0 to `height` | 1.8 |
| `running(speed)` | `speed` | Blocks per tick at a run, above 0 and up to 1. Multiply by 20 for blocks per second | 0.2806 |
| `pacing(paces…)` | `Pace.from(height, share)` | How much of that speed the body has from this height up, above 0 and up to 1. See below | 1 at any height |
| `climbing(share)` | `share` | How much of that speed it has along walls and ceilings, above 0 and up to 1 | 1 |
| `jumping(height, maxGap)` | `height` | How many blocks the feet rise, from 0 to 16 | 1.25 |
| | `maxGap` | The widest gap worth trying, from 0 to 16. 0 means it does not jump gaps | 4 |
| `jumping(heights, maxGap)` | `heights` | A list of heights, if there are several strengths. Each jump uses the weakest one that is enough | n/a |
| `dropping(maxDrop)` | `maxDrop` | The highest drop it takes, whole blocks from 0 to 64. Fall damage is up to your mob | 3 |
| `sprintJumping(on)` | `on` | Jump on a straight run for speed | no |
| `clinging(walls, ceiling)` | `walls` | Walk on walls and ladders in any direction. Needs a `minHeight` of 1 or less | no |
| | `ceiling` | The same for ceilings | no |
| `openingDoors(doors)` | `doors` | Open doors, gates and wooden trapdoors on the way and close them behind. With `false` a shut door is a wall and `press` is never called; the body still passes an open one | yes |
| `usingRoads(roads)` | `roads` | Read and add to the memory of roads, if one is given to the request | yes |

**Speed by height.** A body four blocks tall that can crouch down to one, fast upright and slow on all fours:

```java
MovementProfile.PLAYER.sized(0.8F, 4F, 1F).running(0.3)
        .pacing(Pace.from(1, 0.3), Pace.from(2, 0.6), Pace.from(4, 1))
        .climbing(0.5)
```

| Height now | Share | Blocks per tick |
|---|---|---|
| from 1, below 2 | 0.3 | 0.09 |
| from 2, below 4 | 0.6 | 0.18 |
| 4 | 1 | 0.3 |
| on a wall or a ceiling, at any height | 0.5 | 0.15 |

- The height is the one the body has on this tick, by the room over it. A pace holds up to the next one, and the first one also holds below its height.
- `running` is the top speed, and shares only lower it.
- It counts on the ground only: in the air and in water the height changes nothing.
- The search knows it: a slow crawl is taken only where the way round takes longer.

Every extra block of `maxGap`, every jump strength and walking on walls make the search dearer. Take only what the body needs.

### 4.4. `Navigator.Request`: ask for a way

```java
new Navigator.Request(world, body, target, roads, allowGaps)
new Navigator.Request(world, from, target, roads, allowGaps, needsReturn)
new Navigator.Request(world, from, destinations, roads, allowGaps, needsReturn)
```

| Parameter | Type | Meaning |
|---|---|---|
| `world` | `World` | The world with the profile of this body |
| `body` | `Body` | Search from where the body is now, a wall or a ceiling included. The usual choice |
| `from` | `BlockPos` | Search from the cell the feet are in. Instead of `body`: for a check without a body |
| `target` | `BlockPos` | The cell the **feet** will be in, not the block under them. The place may be unfit: take `world.foothold(target)` |
| `destinations` | `List<BlockPos>` | Several good targets, a list that is not empty. The way leads to the quickest one; which one is in `navigator.target()` |
| `roads` | `Roads` | The memory of roads, or `null` if you do not need it |
| `allowGaps` | `boolean` | `true`: gaps may be jumped. `false`: connected ground only |
| `needsReturn` | `boolean` | `true`: agree only if there is a way back from the target to `from` |

`request.tick()` returns `null` while it searches. The search takes up to 4 ms of a tick, and up to 8 ms from the fifth tick of waiting.

For an answer at once: `Navigator.start(world, from, target)`; with roads and `allowGaps`, `Navigator.start(world, from, target, roads, allowGaps)`; with a way back, `Navigator.workTrip(…)`. These calls hold the server until the search ends. For a far target use `Request`.

### 4.5. `Navigator`: lead the body

| Call | Parameters | Returns |
|---|---|---|
| `tick(body)` | The same body the way was found for | `null`: walking; `Outcome`: the end |
| `aim(body, place)` | `place`: the new cell for the feet | `true`: accepted, or the target is the same. `false`: still searching for the previous new target, or the way is about to end; repeat on the next tick or create a new `Request` |
| `running(speed)` | `speed`: blocks per tick, as in the profile | Nothing. Another speed on the run, see 4.8 |
| `speed()` | | The speed the walk goes at now |
| `refusal()` | | Why there is no way to the last target given to `aim`, or `null`. The body goes on to the previous one meanwhile |
| `target()` | | Where it is going now |
| `foreseenTicks()` | | How many ticks the walk will take, counted from its start |
| `course()` | | Points of the way ahead, one per tick. For drawing |
| `dropped()` | | The part of the way given up because blocks changed |
| `clearance(i)` | The number of a segment in `segments()` | The least height along it, in blocks |

### 4.6. `KeysMoveControl`: keys for a mob

`new KeysMoveControl(mob, keys, profile)` goes into the `moveControl` field.

| Parameter | Type | Meaning |
|---|---|---|
| `mob` | `Mob` | The mob to move |
| `keys` | `Supplier<Input>` | Where to take the keys from: `() -> keys`. With `null` the mob moves as usual |
| `profile` | `MovementProfile` | The same as in `World`. A player if left out |

### 4.7. `Roads`: the memory of roads, optional

`Roads.of(serverLevel, name)`: `serverLevel` is the server level, `name` is the name of the memory file, one for each kind of body, such as `yourmod_courier`. Roads that were walked are saved with the world and used again when the way along them is no longer.

### 4.8. Changing the speed

A creep that turns into a chase:

```java
private World world;

public void pace(double speed) {
    world = world.running(speed);   // the walks to come
    if (way != null) {
        way.running(speed);         // the one under way
    }
}
```

- The body does not stop. The new speed is taken on at the next step on firm ground, never in a jump.
- The rest of the way is foreseen anew. What cannot be done at the new speed, such as a wide gap for a slow body, is gone round.
- The shares by height and for climbing stay.
- Call it when the speed changes, not on every tick: a new speed is taken on at most every 10 ticks.
- A search that is not over yet goes on at the old speed. Call `way.running(speed)` on the `Navigator` it gives.
- `KeysMoveControl` and `getFlyingSpeed` need no change: the speed comes with the keys.

## 5. What comes to the body: `Input`

`KeysMoveControl` does everything but the posture. Read the fields yourself only if you move the body on your own.

| Field | Meaning |
|---|---|
| `forward`, `strafe` | Forward 1, back −1; left 1, right −1; 0 is not pressed |
| `yaw` | The facing in degrees, as in the game: 0 is south, 90 is west |
| `jump`, `sprint`, `sneak` | Jump, sprint, sneak |
| `room` | How much height there is on this tick. Take a posture no higher. 0: only one posture |
| `leap` | The strength of the jump. `keys.jump(profile)` gives the ready number |
| `speed` | The speed at a run on this tick, without the shares. `keys.groundSpeed(profile)` and `keys.airSpeed(profile)` give the ready numbers for `setSpeed` and `getFlyingSpeed` |
| `grip` | Holding on to a wall or a ceiling: `support` is the side of the support, `motion` is the move for this tick. `null` on the ground |

**Posture.** If `minHeight` is less than the height, change the size of the mob to fit `room`: keep the height in `drive`, return it from `getDefaultDimensions` and call `refreshDimensions()`. Otherwise the body gets stuck at a low passage the engine takes for passable. To have the same size on the client, send it through `SynchedEntityData`.

## 6. Errors

### 6.1. Reasons for a refusal: `Outcome`

An `Outcome` comes from two places: `Start.refused()` (never set out) and `Navigator.tick` (the walk ended).

| Field | Meaning |
|---|---|
| `reason()` | A code from the table below. Decide by it |
| `message()` | The same in English words, with coordinates and the obstacle. For a log or a person, not to be parsed |
| `ok()` | `true` only for `ARRIVED` |

| `reason()` | When | What happened | What to do |
|---|---|---|---|
| `ARRIVED` | At the end | The body is at the target | Nothing, this is success. On a wall or a ceiling the body keeps holding on; to let go, call `drive(null)` |
| `NOT_LOADED` | Before it sets out | The target is in a chunk that is not loaded. The engine loads none | Go to the nearest loaded place that way, or wait |
| `NOT_A_PLACE` | Before it sets out | The body cannot stand at the target: no footing, too little room, lava or water | Take `world.foothold(target)`. If it is `null`, choose another target |
| `ENCLOSED` | Before it sets out | The target is in a small room closed on every side | Do not repeat until blocks change |
| `NO_WAY` | Before it sets out and midway | Everything the body can reach was looked at, and the target is not there. `message()` has the nearest point and the obstacle | Do not repeat at once. Another target, a bridge or a stronger profile |
| `SEARCH_LIMIT` | Before it sets out and midway | The search hit its limit of 30,000 places. There may be a way | Go to a nearer target in between |
| `UNSAFE` | Before it sets out and midway | There seems to be a way, but in the forecast the body fails one of its moves | Another target, or another approach to it |
| `NO_RETURN` | Before it sets out | The target can be reached, but there is no way back. Only with `needsReturn` | Do not go, or ask with `needsReturn = false` |
| `STUCK` | Midway | A move failed or blocks changed, and new ways got it nowhere twice | Wait a second and ask again. The failed move is left out of searches for 5 minutes |
| `SEAT` | Midway | A boat or a minecart does not let the body out, or keeps taking it in | Remove it or go around |
| `NO_FOOTING` | Midway | After getting out of a seat there is nothing firm under the body | Wait until the body is on the ground and ask again |
| `OUT_OF_WORLD` | Midway | The body fell below the world | The walk is over |

The reasons of a search come midway when the way broke and a new one was looked for from there. After a refusal midway the engine calls `drive(null)` itself, and the body is free.

Do not ask for the same way every tick after a refusal: a full search is dear. A pause of 10 to 20 ticks goes unnoticed.

Small changes never reach you: the floor vanished, a wall appeared, a door slammed shut. The engine looks for a way around on the run. `message()` says how many times it did.

### 6.2. Exceptions

These are mistakes in code, not in the way. Every `IllegalArgumentException` is thrown by `MovementProfile`.

| Text | Cause |
|---|---|
| `A pace begins at a height…`, `Climbing is a share…` | A share is not above 0 and up to 1, or a height is below 0 or over 32 |
| `Invalid body dimensions or movement limits` | Width, height, speed, `maxGap` or `maxDrop` is outside the limits in 4.3 |
| `A body needs a jump, from 0 to 16 blocks high` | An empty list of jumps, or a height outside the limits |
| `A body on a wall or a ceiling must fit into one cell` | Walls or ceilings are on and `minHeight` is above 1. Call `sized` before `clinging` |
| `NoSuchElementException` | An empty list of `destinations` was given to `Request` |

## 7. If it walks wrong

| What you see | Cause |
|---|---|
| The mob stands still with no errors | `moveControl` was not replaced, or `tick` is not called every tick |
| It turns slowly in a jump and falls short | No `getFlyingSpeed` from the example |
| `STUCK` often, wrong speed | Different profiles in `World` and `KeysMoveControl`, or the size in `EntityType` does not match `sized` |
| It falls off edges | No `maybeBackOffFromEdge` from the example |
| It stands before a door | `press` does not toggle the block |
| It gets stuck in a low passage | The posture does not follow `room` |
| It jerks | The mob's own movement goals are running |
| It thinks for a long time | A far target with a large `maxGap` or walking on walls. Give nearer targets |

`-Dtrodline.profile=true` in the JVM arguments logs the time of every piece of a search. The course of a walk is in the log under `[nav]`.

## 8. Limits

- The forecast counts on the usual attributes of an entity: gravity 0.08 and a step of 0.6 of a block. It does not see potions, enchantments and mods that change them.
- It opens doors only with `openingDoors`, which is on by default. It does not open iron doors and trapdoors, and does not use pistons, buttons or lifts.
- It goes around fences and walls higher than its jump, but may jump onto a single fence post.
- The target must be a place to stand or hold on to. The body swims through water but cannot be sent into it.

## 9. Checklist

1. Implement `Body` on the mob itself, following the example in section 2 without simplifying it.
2. Keep the profile in one constant, changed speeds included: they come with the keys. Give it to `World`, `KeysMoveControl` and `getFlyingSpeed`; use the same size in `EntityType`.
3. Before a request: `level.isLoaded(target)`, then `world.foothold(target)`.
4. For a far target use `Request.tick()`, not `Navigator.start`.
5. For a moving target use `aim`, not a new `Request` every tick.
6. Decide by `reason()`. The text of `message()` may change.
7. Pause after a refusal. `NO_WAY`, `ENCLOSED` and `NOT_A_PLACE` repeat until the world changes.
8. Do not change the place or the speed of the body yourself while a walk is on. For another speed call `running`, see 4.8.
