package dev.revive.forge;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;

/** Test NPC: stands still, goes DOWNED instead of dying, can be revived / shoulder-carried / dragged. UNVERIFIED. */
public class ReviveDummy extends PathfinderMob {
    public ReviveDummy(EntityType<? extends PathfinderMob> type, Level level) {
        super(type, level);
        setPersistenceRequired();
    }

    public static AttributeSupplier.Builder attrs() {
        return PathfinderMob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0)
                .add(Attributes.MOVEMENT_SPEED, 0.25);
    }

    @Override public boolean removeWhenFarAway(double d) { return false; }
}
