package dev.revive.forge;

import dev.revive.core.ReviveConfig;
import dev.revive.core.ReviveManager;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.event.entity.EntityAttributeCreationEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/** UNVERIFIED: not compiled against Forge yet. All behaviour lives in ServerEvents / ClientEvents. */
@Mod(ReviveMod.ID)
public final class ReviveMod {
    public static final String ID = "revive";
    public static final ReviveConfig CONFIG = new ReviveConfig();
    public static final ReviveManager MANAGER = new ReviveManager(CONFIG);
    public static double headshotMultiplier = 1.5;

    public static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, ID);
    public static final RegistryObject<EntityType<ReviveDummy>> DUMMY = ENTITIES.register("dummy",
            () -> EntityType.Builder.<ReviveDummy>of(ReviveDummy::new, MobCategory.MISC).sized(0.6f, 1.8f).clientTrackingRange(10).build("dummy"));

    public ReviveMod() {
        ReviveNet.init();
        ENTITIES.register(FMLJavaModLoadingContext.get().getModEventBus());
        FMLJavaModLoadingContext.get().getModEventBus().addListener(ReviveMod::attributes);
    }

    private static void attributes(EntityAttributeCreationEvent e) { e.put(DUMMY.get(), ReviveDummy.attrs().build()); }
}
