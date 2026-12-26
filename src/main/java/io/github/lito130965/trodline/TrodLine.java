package io.github.lito130965.trodline;

import com.mojang.logging.LogUtils;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

/** Walks a {@link Body} from one place to another by a player's keys. A library: it adds nothing to the game by itself. */
@Mod(TrodLine.MOD_ID)
public final class TrodLine {
    public static final String MOD_ID = "trodline";
    public static final Logger LOGGER = LogUtils.getLogger();
}
