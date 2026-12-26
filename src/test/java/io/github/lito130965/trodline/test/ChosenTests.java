package io.github.lito130965.trodline.test;

import java.lang.reflect.Method;
import java.util.List;
import java.util.stream.Stream;

import io.github.lito130965.trodline.TrodLine;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestRegistry;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;

/**
 * Runs the tests of the classes named by {@code -Ptests} alone (gradle/chosen-tests.gradle). The game can only choose by
 * mod, so there it is told of a mod that has no tests, and the named ones are put into its list here.
 */
@EventBusSubscriber(modid = TrodLine.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class ChosenTests {
    private static final String CLASSES = System.getProperty("gametests.classes", "");

    private ChosenTests() {
    }

    @SubscribeEvent
    @SuppressWarnings("deprecation") // the event's own way in is closed by the choice of the mod
    static void choose(RegisterGameTestsEvent event) throws ClassNotFoundException {
        if (CLASSES.isEmpty()) {
            return;
        }
        for (String name : CLASSES.split(",")) {
            int before = GameTestRegistry.getAllTestFunctions().size();
            tests(Class.forName(name)).forEach(GameTestRegistry::register);
            int found = GameTestRegistry.getAllTestFunctions().size() - before;
            if (found == 0) {
                // A run of nothing would look like a run without failures.
                TrodLine.LOGGER.error("No game tests to run in {}", name);
                System.exit(1);
            }
            TrodLine.LOGGER.info("{} game tests chosen in {}", found, name);
        }
    }

    /** Only the tests: what a batch does before and after itself the game has taken from every class already. */
    private static List<Method> tests(Class<?> type) {
        return Stream.of(type.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(GameTest.class) || method.isAnnotationPresent(GameTestGenerator.class))
                .toList();
    }
}
