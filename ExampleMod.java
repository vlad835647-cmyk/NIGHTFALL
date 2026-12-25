package com.example.examplemod;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

@Mod(ExampleMod.MODID)
public class ExampleMod {
    public static final String MODID = "nightfall";

    // 30 minutes of day + 8 minutes of night, at 20 game ticks per second.
    public static final long DAY_TICKS = 36_000L;
    public static final long NIGHT_TICKS = 9_600L;
    public static final long CYCLE_TICKS = DAY_TICKS + NIGHT_TICKS;
    public static final long WARNING_TICKS = 2_400L;

    public ExampleMod(FMLJavaModLoadingContext context) {
        MinecraftForge.EVENT_BUS.register(new ServerEvents());
    }

    public static class ServerEvents {
        private final Map<ResourceKey<Level>, Long> lastWaveAt = new HashMap<>();
        private final Map<ResourceKey<Level>, Long> bossNightsDone = new HashMap<>();

        @SubscribeEvent
        public void onServerTick(TickEvent.ServerTickEvent event) {
            if (event.phase != TickEvent.Phase.END) return;
            MinecraftServer server = event.getServer();
            for (ServerLevel level : server.getAllLevels()) {
                long worldTick = level.getGameTime();
                long cycleTick = Math.floorMod(worldTick, CYCLE_TICKS);
                long dayNumber = worldTick / CYCLE_TICKS;

                // Stretch the daylight and compress the night while preserving the sun/moon cycle.
                long visualTime;
                if (cycleTick < DAY_TICKS) {
                    visualTime = (cycleTick * 13_000L) / DAY_TICKS;
                } else {
                    visualTime = 13_000L + ((cycleTick - DAY_TICKS) * 11_000L) / NIGHT_TICKS;
                }
                level.setDayTime(dayNumber * 24_000L + visualTime);

                if (cycleTick >= DAY_TICKS) {
                    long nightNumber = dayNumber + 1;
                    long ticksIntoNight = cycleTick - DAY_TICKS;
                    if (ticksIntoNight == 0 || (ticksIntoNight > 0 && ticksIntoNight % 1_600L == 0)) {
                        spawnHordeWave(level, nightNumber);
                    }
                    if (isBossNight(nightNumber) && bossNightsDone.getOrDefault(level.dimension(), -1L) != nightNumber) {
                        spawnBoss(level, nightNumber);
                        bossNightsDone.put(level.dimension(), nightNumber);
                    }
                }
            }
        }

        private boolean isBossNight(long night) {
            return night == 10 || night == 20 || night == 30 || night == 50 || (night > 50 && night % 20 == 0);
        }

        private void spawnHordeWave(ServerLevel level, long night) {
            Random random = new Random(level.getGameTime() ^ night * 31L);
            for (Player player : level.players()) {
                if (player.isSpectator() || player.isCreative()) continue;
                int nearby = level.getEntitiesOfClass(Zombie.class, player.getBoundingBox().inflate(64)).size();
                int cap = 130;
                if (nearby >= cap) continue;
                int count = Math.min(cap - nearby, 8 + (int)Math.min(16, night / 4) + random.nextInt(5));
                for (int i = 0; i < count; i++) {
                    spawnVariant(level, player, random, night);
                }
            }
        }

        private void spawnVariant(ServerLevel level, Player target, Random random, long night) {
            Zombie zombie = EntityType.ZOMBIE.create(level);
            if (zombie == null) return;
            double angle = random.nextDouble() * Math.PI * 2.0;
            double distance = 25 + random.nextDouble() * 18;
            int x = (int)Math.floor(target.getX() + Math.cos(angle) * distance);
            int z = (int)Math.floor(target.getZ() + Math.sin(angle) * distance);
            BlockPos pos = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, new BlockPos(x, 0, z));
            zombie.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, random.nextFloat() * 360F, 0);
            if (!level.noCollision(zombie)) return;

            int kind = random.nextInt(6);
            String name;
            double health = 30, speed = 0.27, damage = 5.0, follow = 64;
            switch (kind) {
                case 0 -> { name = "§cБегун"; health = 22; speed = 0.38; damage = 4.5; }
                case 1 -> { name = "§6Тяжеловес"; health = 85; speed = 0.19; damage = 11; }
                case 2 -> { name = "§2Ползун"; health = 38; speed = 0.31; damage = 6.5; }
                case 3 -> { name = "§7Бронированный"; health = 65; speed = 0.23; damage = 8; }
                case 4 -> { name = "§4Охотник"; health = 42; speed = 0.36; damage = 8; follow = 96; }
                default -> { name = "§aРаздутый"; health = 100; speed = 0.16; damage = 10; }
            }
            double scaling = Math.min(1.8, 1.0 + night * 0.008);
            setAttribute(zombie, Attributes.MAX_HEALTH, health * scaling);
            setAttribute(zombie, Attributes.MOVEMENT_SPEED, speed * Math.min(1.25, scaling));
            setAttribute(zombie, Attributes.ATTACK_DAMAGE, damage * scaling);
            setAttribute(zombie, Attributes.FOLLOW_RANGE, follow);
            zombie.setHealth((float)(health * scaling));
            zombie.setCustomName(Component.literal(name));
            zombie.setCustomNameVisible(true);
            zombie.setPersistenceRequired();
            zombie.setCanBreakDoors(true);
            zombie.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 20 * 60 * 60, 0, false, false));
            zombie.setTarget(target);
            level.addFreshEntity(zombie);
        }

        private void spawnBoss(ServerLevel level, long night) {
            if (level.players().isEmpty()) return;
            Player target = level.players().stream().filter(p -> !p.isSpectator() && !p.isCreative()).findFirst().orElse(null);
            if (target == null) return;
            Zombie boss = EntityType.ZOMBIE.create(level);
            if (boss == null) return;
            Random random = new Random(level.getGameTime() + night * 101L);
            double angle = random.nextDouble() * Math.PI * 2;
            int x = (int)(target.getX() + Math.cos(angle) * 34);
            int z = (int)(target.getZ() + Math.sin(angle) * 34);
            BlockPos pos = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, new BlockPos(x, 0, z));
            boss.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
            if (!level.noCollision(boss)) return;

            String name;
            double hp, damage, speed;
            if (night == 10) { name = "§6КРУШИТЕЛЬ"; hp = 220; damage = 16; speed = 0.24; }
            else if (night == 20) { name = "§4НОЧНОЙ ОХОТНИК"; hp = 280; damage = 13; speed = 0.43; }
            else if (night == 30) { name = "§cТИТАН"; hp = 480; damage = 22; speed = 0.21; }
            else { name = "§5ПРАРОДИТЕЛЬ"; hp = 700; damage = 26; speed = 0.30; }
            double scale = 1.0 + Math.min(1.0, Math.max(0, night - 50) * 0.01);
            setAttribute(boss, Attributes.MAX_HEALTH, hp * scale);
            setAttribute(boss, Attributes.ATTACK_DAMAGE, damage * scale);
            setAttribute(boss, Attributes.MOVEMENT_SPEED, speed);
            setAttribute(boss, Attributes.FOLLOW_RANGE, 128);
            boss.setHealth((float)(hp * scale));
            boss.setCustomName(Component.literal(name));
            boss.setCustomNameVisible(true);
            boss.setPersistenceRequired();
            boss.setCanBreakDoors(true);
            boss.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 20 * 60 * 60, 0, false, false));
            boss.setTarget(target);
            level.addFreshEntity(boss);
            for (Player player : level.players()) {
                player.displayClientMessage(Component.literal("§4⚠ ПРИБЛИЖАЕТСЯ БОСС: " + name), false);
            }
        }

        private void setAttribute(Zombie zombie, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute, double value) {
            if (zombie.getAttribute(attribute) != null) zombie.getAttribute(attribute).setBaseValue(value);
        }

        @SubscribeEvent
        public void onBlockBreak(BlockEvent.BreakEvent event) {
            if (!(event.getLevel() instanceof ServerLevel level)) return;
            Player player = event.getPlayer();
            attractNearby(level, player, 48);
        }

        @SubscribeEvent
        public void onPlayerHurt(LivingHurtEvent event) {
            if (event.getEntity() instanceof Player player && player.level() instanceof ServerLevel level) {
                attractNearby(level, player, 64);
            }
        }

        private void attractNearby(ServerLevel level, Player player, double radius) {
            for (Zombie zombie : level.getEntitiesOfClass(Zombie.class, player.getBoundingBox().inflate(radius))) {
                zombie.setTarget(player);
            }
        }
    }

    @Mod.EventBusSubscriber(modid = MODID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
    public static class ClientEvents {
        @SubscribeEvent
        public static void onOverlay(RenderGuiOverlayEvent.Post event) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null || mc.player == null) return;
            long worldTick = mc.level.getGameTime();
            long cycleTick = Math.floorMod(worldTick, CYCLE_TICKS);
            long dayNumber = worldTick / CYCLE_TICKS;
            String message = null;
            int color = 0xFFFFFF;
            if (cycleTick >= DAY_TICKS - WARNING_TICKS && cycleTick < DAY_TICKS) {
                message = "⚠ СКОРО НАСТУПИТ НОЧЬ";
                color = 0xFFFF55;
            } else if (cycleTick >= DAY_TICKS && cycleTick < DAY_TICKS + 200) {
                message = "НАСТУПИЛА НОЧЬ № " + (dayNumber + 1);
                color = 0xFF5555;
            } else if (cycleTick < 200 && dayNumber > 0) {
                message = "НАСТУПИЛ ДЕНЬ";
                color = 0x55FF77;
            } else if (cycleTick >= DAY_TICKS) {
                message = "НОЧЬ № " + (dayNumber + 1);
                color = 0xFF7777;
            }
            if (message != null) {
                int x = event.getWindow().getGuiScaledWidth() / 2;
                event.getGuiGraphics().drawCenteredString(mc.font, Component.literal(message), x, 12, color);
            }
        }
    }
}
