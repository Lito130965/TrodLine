# TrodLine: подключение и API

Версия 0.2.0, Minecraft 1.21.1, NeoForge 21.1.200 и новее, Java 21. Пакет `io.github.lito130965.trodline`, идентификатор мода `trodline`.

TrodLine находит путь и проводит по нему живое существо клавишами игрока: бег, прыжки, лестницы, вода, двери, а если разрешить — стены и потолок.

| Решает TrodLine | Решает ваш мод |
|---|---|
| Есть ли путь и какой | Куда идти и когда |
| Какие клавиши держать в этот такт | Кого тело видит, за кем гонится |
| Когда путь сломался и как его обойти | Что делать после отказа |
| Сколько места по высоте | Какую позу принять, анимация |

Блоков TrodLine не ставит и не ломает. Нет пути — вернёт отказ с причиной.

## 1. Подключение

1. Положите `trodline-0.2.0.jar` в папку `libs` своего мода. Собрать его самому: `gradlew jar`, файл появится в `build/libs`.
2. В `build.gradle`:

```groovy
dependencies {
    implementation files('libs/trodline-0.2.0.jar')
}
```

3. В `src/main/resources/META-INF/neoforge.mods.toml` (вместо `yourmod` — ваш идентификатор):

```toml
[[dependencies.yourmod]]
    modId="trodline"
    type="required"
    versionRange="[0.2.0,)"
    ordering="AFTER"
    side="BOTH"
```

Игроку в папку `mods` нужны оба файла: ваш мод и TrodLine.

## 2. Готовый пример

Моб целиком. Чтобы он пошёл, вызовите `send(место)`.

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
    /** Размеры те же, что у EntityType этого моба. */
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

    /** Послать к месту. На бегу цель меняется без остановки. */
    public void send(BlockPos place) {
        if (way != null && way.aim(this, place)) {
            return;
        }
        way = null;
        drive(null);
        search = new Navigator.Request(world, this, place, null, true);
    }

    /** Чем кончился поход. */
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

    // Чтобы тело двигалось так, как его видит прогноз

    @Override
    protected float getFlyingSpeed() {
        return PROFILE.airSpeed(isSprinting());
    }

    @Override
    protected Vec3 maybeBackOffFromEdge(Vec3 motion, MoverType mover) {
        return keys != null && keys.sneak() && onGround() ? Physics.backOffEdge(getBoundingBox(), motion, world) : motion;
    }
}
```

## 3. Порядок вызовов

```
Request.tick()  каждый такт ── null ──> ещё ищет, тело стоит
      │
      ├─ Start.refused()   != null ──> отказ, причина в Outcome
      └─ Start.navigator() != null ──> путь есть
                 │
         Navigator.tick(body) каждый такт ── null ──> идёт
                 └─ Outcome ──> дошёл или сорвалось
```

- Всё вызывается на потоке сервера, один раз за такт, до `moveControl`. Для моба это `customServerAiStep`.
- Один `Request` — один поиск, один `Navigator` — один поход одного тела. После ответа не используйте их снова.
- `World` создайте один раз на тело и держите: он смотрит на блоки глазами своего профиля.
- Своих целей движения (`Goal`) и `getNavigation().moveTo` у моба в это время быть не должно: они спорят за те же клавиши.
- Остановить поход: перестаньте вызывать `tick`, забудьте `Navigator` и вызовите `drive(null)`.

## 4. Входные параметры

### 4.1. `Body` — тело, реализуете вы

| Метод | Когда вызывается | Что должен делать |
|---|---|---|
| `LivingEntity entity()` | Постоянно | Вернуть само существо. Движок читает место, скорость, опору. Не `null` |
| `void drive(Input keys)` | Каждый такт похода | Запомнить клавиши до следующего вызова. `null` — отпустить: поход кончился |
| `Input keys()` | Каждый такт | Вернуть то, что пришло в последний `drive`, в том числе `null` |
| `void press(BlockHitResult hit)` | У закрытой двери, калитки, деревянного люка. С `openingDoors(false)` — никогда | Сразу переключить этот блок. Если он не переключился, движок попробует снова, а потом сочтёт ход неудачным |

### 4.2. `new World(level, profile)`

| Параметр | Тип | Значение |
|---|---|---|
| `level` | `Level` | Мир, где тело находится. При смене измерения создайте новый `World` |
| `profile` | `MovementProfile` | Кто ходит. Без него — игрок |

### 4.3. `MovementProfile` — какое тело

Начните с `MovementProfile.PLAYER` и измените, чем тело отличается. Каждый вызов возвращает новый профиль.

| Вызов | Параметр | Единицы и границы | У игрока |
|---|---|---|---|
| `sized(width, height)` | `width` | Ширина в блоках, больше 0 и до 1. Двери проходит тело до 0,8 | 0,6 |
| | `height` | Рост в блоках, до 32 | 1,8 |
| `sized(width, height, minHeight)` | `minHeight` | Наименьший рост, если тело умеет пригнуться. От 0 до `height` | 1,8 |
| `running(speed)` | `speed` | Блоков за такт на бегу, больше 0 и до 1. Умножьте на 20 — блоки в секунду | 0,2806 |
| `jumping(height, maxGap)` | `height` | На сколько блоков поднимаются ноги, от 0 до 16 | 1,25 |
| | `maxGap` | Самый широкий разрыв, который стоит пробовать, от 0 до 16. 0 — не прыгает через разрывы | 4 |
| `jumping(heights, maxGap)` | `heights` | Список высот, если усилий несколько. На каждый прыжок берётся самое слабое, которого хватает | — |
| `dropping(maxDrop)` | `maxDrop` | С какой высоты спрыгивает, целые блоки от 0 до 64. Урон от падения — забота вашего моба | 3 |
| `sprintJumping(on)` | `on` | Прыгать на прямой ради скорости | нет |
| `clinging(walls, ceiling)` | `walls` | Ходить по стенам и лестницам в любую сторону. Нужен `minHeight` не больше 1 | нет |
| | `ceiling` | То же по потолку | нет |
| `openingDoors(doors)` | `doors` | Открывать двери, калитки и деревянные люки на пути и закрывать их за собой. `false` — закрытая дверь считается стеной, `press` не вызывается; через уже открытую тело проходит | да |
| `usingRoads(roads)` | `roads` | Читать и пополнять память дорог, если её передали в запрос | да |

Каждый лишний блок `maxGap`, каждое усилие прыжка и ходьба по стенам удорожают поиск. Берите столько, сколько телу нужно.

### 4.4. `Navigator.Request` — попросить путь

```java
new Navigator.Request(world, body, target, roads, allowGaps)
new Navigator.Request(world, from, target, roads, allowGaps, needsReturn)
new Navigator.Request(world, from, destinations, roads, allowGaps, needsReturn)
```

| Параметр | Тип | Значение |
|---|---|---|
| `world` | `World` | Мир с профилем этого тела |
| `body` | `Body` | Искать от места, где тело сейчас, в том числе со стены и потолка. Обычный выбор |
| `from` | `BlockPos` | Искать от клетки, где стоят ноги. Вместо `body`: для проверки без тела |
| `target` | `BlockPos` | Клетка, где окажутся **ноги**, а не блок под ними. Место может быть непригодным — возьмите `world.foothold(target)` |
| `destinations` | `List<BlockPos>` | Несколько годных целей, непустой список. Путь ведёт к той, до которой быстрее; куда именно — `navigator.target()` |
| `roads` | `Roads` | Память дорог или `null`, если она не нужна |
| `allowGaps` | `boolean` | `true` — можно прыгать через разрывы. `false` — только по связанной земле |
| `needsReturn` | `boolean` | `true` — согласиться, только если от цели есть путь обратно к `from` |

`request.tick()` возвращает `null`, пока ищет. За такт поиск занимает до 4 мс, с пятого такта ожидания до 8 мс.

Ответ сразу, без ожидания: `Navigator.start(world, from, target)`, с дорогами и `allowGaps` — `Navigator.start(world, from, target, roads, allowGaps)`, с путём обратно — `Navigator.workTrip(…)`. Эти вызовы держат сервер до конца поиска. Для далёкой цели берите `Request`.

### 4.5. `Navigator` — вести

| Вызов | Параметры | Возвращает |
|---|---|---|
| `tick(body)` | То же тело, для которого искали | `null` — идёт; `Outcome` — конец |
| `aim(body, place)` | `place` — новая клетка ног | `true` — принято или цель та же. `false` — ещё ищет к прежней новой цели или путь уже кончается: повторите в следующий такт или создайте новый `Request` |
| `refusal()` | | Почему к последней цели `aim` нет пути, или `null`. Тело при этом идёт к прежней |
| `target()` | | Куда идёт сейчас |
| `foreseenTicks()` | | За сколько тактов дойдёт, считая от начала похода |
| `course()` | | Точки пути впереди, по одной на такт. Для отрисовки |
| `dropped()` | | Часть пути, от которой отказались из-за перемен в блоках |
| `clearance(i)` | Номер отрезка из `segments()` | Наименьшая высота на нём, в блоках |

### 4.6. `KeysMoveControl` — клавиши для моба

`new KeysMoveControl(mob, keys, profile)` ставится в поле `moveControl`.

| Параметр | Тип | Значение |
|---|---|---|
| `mob` | `Mob` | Моб, которого двигать |
| `keys` | `Supplier<Input>` | Откуда брать клавиши: `() -> keys`. `null` — моб ходит обычным образом |
| `profile` | `MovementProfile` | Тот же, что у `World`. Без него — игрок |

### 4.7. `Roads` — память дорог, по желанию

`Roads.of(serverLevel, name)`: `serverLevel` — мир сервера, `name` — имя файла памяти, своё для каждого вида тел, например `yourmod_courier`. Пройденные дороги сохраняются вместе с миром и берутся снова, если путь по ним не дольше.

## 5. Что приходит в тело: `Input`

`KeysMoveControl` исполняет всё, кроме позы. Разбирать поля нужно, если вы двигаете тело сами.

| Поле | Значение |
|---|---|
| `forward`, `strafe` | Вперёд 1, назад −1; влево 1, вправо −1; 0 — не нажато |
| `yaw` | Поворот в градусах, как в игре: 0 — юг, 90 — запад |
| `jump`, `sprint`, `sneak` | Прыжок, бег, крадучись |
| `room` | Сколько места по высоте в этот такт. Примите позу не выше. 0 — поза одна |
| `leap` | Усилие прыжка. Готовое число даёт `keys.jump(profile)` |
| `grip` | Держится за стену или потолок: `support` — сторона опоры, `motion` — сдвиг за такт. На земле `null` |

**Поза.** Если `minHeight` меньше роста, меняйте размеры моба под `room`: сохраните высоту в `drive`, верните её из `getDefaultDimensions` и вызовите `refreshDimensions()`. Иначе тело упрётся в низкий проход, который движок считает проходимым. Чтобы размер совпал у клиента, передавайте его через `SynchedEntityData`.

## 6. Ошибки

### 6.1. Причины отказа: `Outcome`

`Outcome` приходит из двух мест: `Start.refused()` (не вышел в путь) и `Navigator.tick` (кончил поход).

| Поле | Значение |
|---|---|
| `reason()` | Код из таблицы. По нему принимайте решение |
| `message()` | То же словами, по-английски, с координатами и препятствием. Для лога и человека, не разбирайте программой |
| `ok()` | `true` только при `ARRIVED` |

| `reason()` | Когда | Что случилось | Что делать |
|---|---|---|---|
| `ARRIVED` | В конце | Тело у цели | Ничего, это успех. На стене или потолке тело продолжает держаться: отпустить — `drive(null)` |
| `NOT_LOADED` | До выхода | Цель в незагруженном чанке. Движок чанков не грузит | Идти к ближайшему загруженному месту в ту сторону или ждать |
| `NOT_A_PLACE` | До выхода | На цели нельзя стоять: нет опоры, мало места, там лава или вода | Взять `world.foothold(target)`. Если он `null`, выбрать другую цель |
| `ENCLOSED` | До выхода | Цель в маленькой комнате, закрытой со всех сторон | Не повторять, пока блоки не изменятся |
| `NO_WAY` | До выхода и в пути | Осмотрено всё, куда тело может дойти, цели там нет. В `message()` ближайшая точка и препятствие | Не повторять сразу. Другая цель, мост или профиль сильнее |
| `SEARCH_LIMIT` | До выхода и в пути | Поиск упёрся в предел 30 000 мест. Путь может существовать | Идти к промежуточной цели ближе |
| `UNSAFE` | До выхода и в пути | Путь на вид есть, но в прогнозе тело срывается на одном из ходов | Другая цель или другой подход к ней |
| `NO_RETURN` | До выхода | Дойти можно, вернуться нельзя. Бывает только с `needsReturn` | Не ходить или спросить с `needsReturn = false` |
| `STUCK` | В пути | Ход не удался или блоки изменились, и новые пути дважды ничего не дали | Подождать секунду и спросить заново. Неудачный ход 5 минут исключён из поиска |
| `SEAT` | В пути | Лодка или вагонетка не выпускает тело или сажает его снова и снова | Убрать её или обойти |
| `NO_FOOTING` | В пути | После высадки под телом нет твёрдой опоры | Дождаться, пока тело окажется на земле, и спросить заново |
| `OUT_OF_WORLD` | В пути | Тело упало ниже мира | Поход окончен |

«В пути» причины поиска приходят, когда путь сломался и новый искался с полдороги. После отказа в пути движок сам вызывает `drive(null)`, тело свободно.

Не спрашивайте тот же путь каждый такт после отказа: полный поиск дорог. Пауза в 10–20 тактов незаметна.

Мелкие перемены до вас не доходят: исчез пол, выросла стена, захлопнулась дверь — движок сам ищет обход на бегу. Число обходов есть в `message()`.

### 6.2. Исключения

Это ошибки в коде, а не в пути. Все `IllegalArgumentException` бросает `MovementProfile`.

| Текст | Причина |
|---|---|
| `Invalid body dimensions or movement limits` | Ширина, рост, скорость, `maxGap` или `maxDrop` вне границ из 4.3 |
| `A body needs a jump, from 0 to 16 blocks high` | Пустой список прыжков или высота вне границ |
| `A body on a wall or a ceiling must fit into one cell` | Включены стены или потолок, а `minHeight` больше 1. Вызовите `sized` раньше `clinging` |
| `NoSuchElementException` | В `Request` передан пустой список `destinations` |

## 7. Если ходит не так

| Что видно | Причина |
|---|---|
| Моб стоит, ошибок нет | `moveControl` не заменён, или `tick` не вызывается каждый такт |
| Медленно поворачивает в прыжке, не долетает | Нет `getFlyingSpeed` из примера |
| Частые `STUCK`, скорость не та | Профиль в `World` и `KeysMoveControl` разный, или размеры `EntityType` не совпадают с `sized` |
| Срывается с краёв | Нет `maybeBackOffFromEdge` из примера |
| Стоит перед дверью | `press` не переключает блок |
| Застревает в низком проходе | Не меняется поза по `room` |
| Дёргается | Работают свои цели движения моба |
| Подолгу думает | Далёкая цель при большом `maxGap` или ходьбе по стенам. Давайте цели ближе |

`-Dtrodline.profile=true` в аргументах JVM пишет в лог время каждого куска поиска. Ход похода виден в логе по метке `[nav]`.

## 8. Границы

- Прогноз считает обычные свойства существа: притяжение 0,08 и шаг 0,6 блока. Зелья, чары и моды, которые их меняют, он не видит.
- Двери открывает только с флагом `openingDoors`, по умолчанию он включён. Железные двери и люки, поршни, кнопки и лифты движок не открывает.
- Заборы и стенки выше прыжка обходит, на одиночный столб забора запрыгнуть может.
- Цель должна быть местом, где стоят или держатся. Через воду тело плывёт, но послать его в воду нельзя.

## 9. Памятка агенту

1. Реализуй `Body` на самом мобе по примеру из раздела 2, не упрощая его.
2. Профиль — одна константа. Передай её в `World`, `KeysMoveControl` и `getFlyingSpeed`; размеры `EntityType` те же.
3. Перед запросом: `level.isLoaded(target)`, затем `world.foothold(target)`.
4. Далёкая цель — `Request.tick()`, не `Navigator.start`.
5. Движущаяся цель — `aim`, не новый `Request` каждый такт.
6. Решай по `reason()`. Текст `message()` может измениться.
7. После отказа ставь паузу. `NO_WAY`, `ENCLOSED` и `NOT_A_PLACE` без перемен в мире повторятся.
8. Не меняй положение и скорость тела сам, пока поход идёт.
