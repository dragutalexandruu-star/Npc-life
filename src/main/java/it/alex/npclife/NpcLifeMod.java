package it.alex.npclife;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import it.alex.npclife.items.NpcLifeItems;
import it.alex.npclife.trade.TradeService;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.biome.v1.BiomeModifications;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectors;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricEntityTypeBuilder;
import net.minecraft.commands.Commands;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.SpawnPlacementTypes;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class NpcLifeMod implements ModInitializer {
    public static final String MOD_ID = "npclife";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static final EntityType<NpcEntity> NPC = Registry.register(
            BuiltInRegistries.ENTITY_TYPE,
            ResourceLocation.fromNamespaceAndPath(MOD_ID, "npc"),
            FabricEntityTypeBuilder.create(MobCategory.CREATURE, NpcEntity::new)
                    .dimensions(EntityDimensions.scalable(0.6f, 1.95f))
                    .trackRangeBlocks(64)
                    .trackedUpdateRate(3)
                    .build());

    public static final Item NPC_SPAWN_EGG = Registry.register(
            BuiltInRegistries.ITEM,
            ResourceLocation.fromNamespaceAndPath(MOD_ID, "npc_spawn_egg"),
            new SpawnEggItem(NPC, 0x3B7A3B, 0xE8C39E, new Item.Properties()));

    @Override
    public void onInitialize() {
        NpcLifeConfig.load();
        NpcLifeItems.registerAll();
        CampManager.register();
        FabricDefaultAttributeRegistry.register(NPC, NpcEntity.createAttributes());
        ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.SPAWN_EGGS)
                .register(entries -> entries.accept(NPC_SPAWN_EGG));

        // Via principale (nuova direzione): accampamenti scoperti esplorando (CampManager).
        // Spawn naturale di NPC singoli: solo se attivato in config (default OFF).
        if (NpcLifeConfig.naturalSingleSpawn) {
            BiomeModifications.addSpawn(BiomeSelectors.foundInOverworld(), MobCategory.CREATURE, NPC, 1, 1, 2);
        }
        SpawnPlacements.register(NPC, SpawnPlacementTypes.ON_GROUND,
                Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, Mob::checkMobSpawnRules);

        // Comando /npc spawn : fa apparire un NPC davanti a te
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                dispatcher.register(Commands.literal("npc")
                        .then(Commands.literal("spawn")
                                .requires(source -> source.hasPermission(2))
                                .executes(context -> {
                                    var player = context.getSource().getPlayerOrException();
                                    ServerLevel level = context.getSource().getLevel();
                                    NpcEntity npc = NPC.create(level);
                                    if (npc != null) {
                                        npc.moveTo(player.getX() + 2, player.getY(), player.getZ() + 2,
                                                player.getYRot(), 0);
                                        npc.setHome(player.blockPosition());
                                        npc.ensureIdentity();
                                        level.addFreshEntity(npc);
                                        context.getSource().sendSuccess(
                                                () -> Component.literal("NPC creato: " + npc.getDisplayName().getString()
                                                        + " (" + npc.getJob() + ")"), false);
                                    }
                                    return Command.SINGLE_SUCCESS;
                                }))
                        .then(Commands.literal("camp")
                                .requires(source -> source.hasPermission(2))
                                .then(Commands.literal("at")
                                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                                        .executes(context -> {
                                                            CampManager.CampSpawnResult result =
                                                                    CampManager.trySpawnCampAt(
                                                                            context.getSource().getLevel(),
                                                                            IntegerArgumentType.getInteger(context, "x"),
                                                                            IntegerArgumentType.getInteger(context, "z"));
                                                            if (result.ok()) {
                                                                context.getSource().sendSuccess(
                                                                        () -> Component.literal(result.message()), false);
                                                            } else {
                                                                context.getSource().sendFailure(
                                                                        Component.literal(result.message()));
                                                            }
                                                            return Command.SINGLE_SUCCESS;
                                                        }))))
                                .executes(context -> {
                                    var player = context.getSource().getPlayerOrException();
                                    if (context.getSource().getLevel().dimension() != Level.OVERWORLD) {
                                        context.getSource().sendFailure(Component.literal(
                                                "Gli accampamenti esistono solo in overworld."));
                                        return 0;
                                    }
                                    CampManager.CampSpawnResult result =
                                            CampManager.trySpawnCampManual(
                                                    context.getSource().getLevel(), player);
                                    if (result.ok()) {
                                        context.getSource().sendSuccess(
                                                () -> Component.literal(result.message()), false);
                                    } else {
                                        context.getSource().sendFailure(
                                                Component.literal(result.message()));
                                    }
                                    return Command.SINGLE_SUCCESS;
                                }))
                        .then(Commands.literal("debug")
                                .requires(source -> source.hasPermission(2)
                                        || (source.getPlayer() != null && source.getServer().isSingleplayerOwner(source.getPlayer().getGameProfile())))
                                .then(Commands.literal("camp").executes(context -> {
                                    ServerLevel level = context.getSource().getLevel();
                                    var registry = CampRegistry.get(level);
                                    StringBuilder sb = new StringBuilder("QA campi=" + registry.camps().size());
                                    for (var camp : registry.camps()) {
                                        sb.append(" | centro=").append(camp.center.toShortString())
                                          .append(" gate=").append(camp.gatePos == null ? "?" : camp.gatePos.toShortString())
                                          .append(" lettiClaim=").append(camp.bedClaims.size())
                                          .append(" leader=").append(camp.leaderName == null || camp.leaderName.isEmpty() ? "?" : camp.leaderName)
                                          .append(" vice=").append(camp.viceName == null || camp.viceName.isEmpty() ? "-" : camp.viceName)
                                          .append(" bacheca[").append(camp.spatialBoard.summary().replace('=', ':')).append("]");
                                    }
                                    boolean auditShown = false;
                                    for (NpcEntity npc : level.getEntitiesOfClass(NpcEntity.class,
                                            new net.minecraft.world.phys.AABB(
                                                context.getSource().getPosition(),
                                                context.getSource().getPosition()).inflate(64))) {
                                        if (!auditShown) { sb.append("\nQA audit ").append(npc.auditSettlement(level).summary()); auditShown = true; }
                                        sb.append("\nQA npc=").append(npc.getDisplayName().getString())
                                          .append(" id=").append(npc.getUUID().toString(), 0, 8)
                                          .append(" ").append(npc.buildSummary())
                                          .append(" pos=").append(npc.blockPosition().toShortString())
                                          .append(" obiettivo=").append(npc.objectiveFocusId())
                                          .append(" incarico=").append(npc.objectiveTask())
                                          .append(" esecutore=").append(npc.campNeedKind().isEmpty() ? "-" : npc.campNeedKind())
                                          .append(" ruolo=").append(npc.jobName())
                                          .append(" leader=").append(npc.isLeaderActing() ? "si" : "no")
                                          .append(" surplus=").append(npc.chestSurplusNow() ? "si" : "no")
                                          .append(" letto=").append(npc.bedPosition() == null ? "-" : npc.bedPosition().toShortString())
                                          .append(" posa=").append(npc.getPose())
                                          .append(" tick=").append(npc.ticksAlive).append(" ").append(npc.vitalitySummary())
                                          .append(" azioni=").append(npc.metrics.summary())
                                          .append(" memoria[").append(npc.spatialSummary().replace('=', ':')).append("]");
                                    }
                                    String msg = sb.toString();
                                    context.getSource().sendSuccess(() -> Component.literal(msg), false);
                                    return Command.SINGLE_SUCCESS;
                                })))
                        .then(Commands.literal("trade")
                                .then(Commands.literal("status")
                                        .executes(context -> {
                                            String message = TradeService.status(
                                                    context.getSource().getServer());
                                            context.getSource().sendSuccess(
                                                    () -> Component.literal(message), false);
                                            return Command.SINGLE_SUCCESS;
                                        })))
                        // /npc pregen stop|resume|status (permesso 2):
                        // stop interrompe sempre e persiste la pausa,
                        // resume riprende (nuovo budget se esaurito).
                        .then(Commands.literal("pregen")
                                .then(Commands.literal("stop")
                                        .requires(source -> source.hasPermission(2)
                                                || (source.getPlayer() != null && source.getServer().isSingleplayerOwner(source.getPlayer().getGameProfile())))
                                        .executes(context -> {
                                            String message = CampManager.pregenStop(
                                                    context.getSource().getServer());
                                            context.getSource().sendSuccess(
                                                    () -> Component.literal(message), false);
                                            return Command.SINGLE_SUCCESS;
                                        }))
                                .then(Commands.literal("resume")
                                        .requires(source -> source.hasPermission(2)
                                                || (source.getPlayer() != null && source.getServer().isSingleplayerOwner(source.getPlayer().getGameProfile())))
                                        .executes(context -> {
                                            String message = CampManager.pregenResume(
                                                    context.getSource().getServer());
                                            context.getSource().sendSuccess(
                                                    () -> Component.literal(message), false);
                                            return Command.SINGLE_SUCCESS;
                                        }))
                                .then(Commands.literal("status")
                                        .executes(context -> {
                                            String message = CampManager.pregenStatus(
                                                    context.getSource().getServer());
                                            context.getSource().sendSuccess(
                                                    () -> Component.literal(message), false);
                                            return Command.SINGLE_SUCCESS;
                                        })))));
        LOGGER.info("NPC Life caricata: gli NPC iniziano a vivere nel mondo.");
    }
}
