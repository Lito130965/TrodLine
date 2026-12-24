package dev.lito.liwalk;

import com.mojang.logging.LogUtils;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

/** Walks a {@link Body} from one place to another by a player's keys. A library: it adds nothing to the game by itself. */
@Mod(LiWalk.MOD_ID)
public final class LiWalk {
    public static final String MOD_ID = "liwalk";
    public static final Logger LOGGER = LogUtils.getLogger();
}
