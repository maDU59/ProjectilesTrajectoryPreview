package fr.madu59.ptp.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.joml.Vector3f;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;

import fr.madu59.ptp.HandshakeNetworking.HANDSHAKE_C2SPayload;
import fr.madu59.ptp.Ptp;
import fr.madu59.ptp.client.compat.ModCompat;
import fr.madu59.ptp.client.config.Option;
import fr.madu59.ptp.client.config.SettingsManager;
import fr.madu59.ptp.client.config.configscreen.PtpConfigScreen;
import fr.madu59.ptp.client.physics.PhysicsStep;
import fr.madu59.ptp.client.physics.PreviewImpact;
import fr.madu59.ptp.client.physics.ProjectileData;
import fr.madu59.ptp.client.registry.ProjectileRegistry;
import fr.madu59.ptp.client.util.RenderUtils;
import org.lwjgl.glfw.GLFW;

@Mod(value = Ptp.MOD_ID, dist = Dist.CLIENT)
public class PtpClient {

    private static final Minecraft client = Minecraft.getInstance();
    public static final Logger LOGGER = LogManager.getLogger("ptpClient");
    private static boolean serverHasMod = false;
    private static KeyMapping itemDropKey;
    private static KeyMapping toggleKey;
    private static InteractionHand interactionHand = InteractionHand.MAIN_HAND;

    public PtpClient(ModContainer container, IEventBus bus){
        NeoForge.EVENT_BUS.register(PtpConfigScreen.class);
        container.registerExtensionPoint(IConfigScreenFactory.class, (client, parent) -> {
            return new PtpConfigScreen(parent);
        });
        ProjectileRegistry.init();
        bus.addListener(PtpClient::registerKeyMappings);
        NeoForge.EVENT_BUS.addListener(PtpClient::onClientLoggingIn);
        NeoForge.EVENT_BUS.addListener(PtpClient::onRenderLevelStage);
        NeoForge.EVENT_BUS.addListener(PtpClient::onClientTickPost);
    }

    public static void onRenderLevelStage(final RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            renderOverlay(event);
        }
    }

    public static void onClientTickPost(final ClientTickEvent.Post event) {
        while (toggleKey.consumeClick()) {
            SettingsManager.SHOW_TRAJECTORY.setToNextValue();
        }
    }

    public static void onClientLoggingIn(final ClientPlayerNetworkEvent.LoggingIn event) {
        Minecraft client = Minecraft.getInstance();
        serverHasMod = false;

        if (client.hasSingleplayerServer() || (client.getCurrentServer() != null && client.getCurrentServer().isLan())) {
            serverHasMod = true;
            return;
        }

        ClientPacketListener connection = client.getConnection();
        serverHasMod = connection != null && connection.hasChannel(HANDSHAKE_C2SPayload.ID);

        if (serverHasMod) {
            Ptp.LOGGER.info("[PTP] Server has mod installed!");
        } else {
            Ptp.LOGGER.info("[PTP] Server mod is missing or incompatible.");
        }
    }

    public static void renderOverlay(RenderLevelStageEvent context) {
        Player player = client.player;
        if (player == null) return;

        interactionHand = InteractionHand.MAIN_HAND;
        ItemStack itemStack = player.getMainHandItem();
        int handMultiplier = client.options.mainHand().get() == HumanoidArm.RIGHT? 1:-1;

        if (itemDropKey.isDown()){
            showItemTrajectory(context, player, ProjectileData.getDropTrajectory(player), handMultiplier);
        }
        else{
            List<ProjectileData> projectileDataList = ProjectileData.getItemsData(itemStack, player, true);
            if(projectileDataList.isEmpty()){
                if(SettingsManager.ENABLE_OFFHAND.getValue() == false) return;

                interactionHand = InteractionHand.OFF_HAND;
                itemStack = player.getOffhandItem();
                handMultiplier = -handMultiplier;
                projectileDataList = ProjectileData.getItemsData(itemStack, player, false);

                if(projectileDataList.isEmpty()) return;
            }
            showProjectileTrajectory(context, player, projectileDataList, handMultiplier);
        }

        MultiBufferSource.BufferSource bufferSource = Minecraft.getInstance().renderBuffers().bufferSource();
        bufferSource.endBatch(RenderType.debugFilledBox());
        bufferSource.endBatch(RenderType.lines());
    }

    private static void showItemTrajectory(RenderLevelStageEvent context, Player player, ProjectileData projectileData, int handMultiplier) {
        if(!isEnabled(projectileData)) return;
        float tickProgress = getTickProgress();
        Vec3 eye = player.getEyePosition(tickProgress);
        Vec3 pos = projectileData.position == null? player.getEyePosition() : projectileData.position;
        Vec3 handToEyeDelta = GetHandToEyeDelta(player, projectileData.offset, pos, eye, handMultiplier, tickProgress);

        PreviewImpact previewImpact = calculateTrajectory(pos, player, projectileData, false);

        int color = SettingsManager.getARGBColorFromSetting(SettingsManager.TRAJECTORY_COLOR.getValue(), SettingsManager.TRAJECTORY_OPACITY.getValue(), null);

        renderTrajectory(context, previewImpact.trajectoryPoints, handToEyeDelta, color, previewImpact.hasHit);
    }

    private static void showProjectileTrajectory(RenderLevelStageEvent context, Player player, List<ProjectileData> projectileDataList, int handMultiplier) {
        float tickProgress = getTickProgress();
        Vec3 eye = player.getEyePosition(tickProgress);

        for(ProjectileData projectileData : projectileDataList){

            if (!isEnabled(projectileData)) continue;

            Vec3 pos = projectileData.position == null? player.getEyePosition() : projectileData.position;
            Vec3 handToEyeDelta = GetHandToEyeDelta(player, projectileData.offset, pos, eye, handMultiplier, tickProgress);

            PreviewImpact previewImpact = calculateTrajectory(pos, player, projectileData, true);

            Option.State value = SettingsManager.HIGHLIGHT_TARGETS.getValue();
            if(value != Option.State.DISABLED){
                if(value != Option.State.TARGET_IS_ENTITY && previewImpact.impact != null && previewImpact.impact.getType() == HitResult.Type.BLOCK  && previewImpact.impact instanceof BlockHitResult blockHitResult) {
                    BlockPos impactPos = blockHitResult.getBlockPos();
                    RenderUtils.renderFilledBox(context, impactPos.getX(), impactPos.getY(), impactPos.getZ(), impactPos.getX()+1, impactPos.getY()+1, impactPos.getZ()+1, SettingsManager.convertColorToFloat(SettingsManager.getColorFromSetting(SettingsManager.HIGHLIGHT_COLOR.getValue())), SettingsManager.convertAlphaToFloat(SettingsManager.getAlphaFromSetting(SettingsManager.HIGHLIGHT_OPACITY.getValue())));
                }
                else if(previewImpact.entityImpact != null) {
                    AABB entityBoundingBox = previewImpact.entityImpact.getBoundingBox().inflate(previewImpact.entityImpact.getPickRadius());
                    RenderUtils.renderFilledBox(context, entityBoundingBox.minX, entityBoundingBox.minY, entityBoundingBox.minZ, entityBoundingBox.maxX, entityBoundingBox.maxY, entityBoundingBox.maxZ, SettingsManager.convertColorToFloat(SettingsManager.getColorFromSetting(SettingsManager.HIGHLIGHT_COLOR.getValue(), previewImpact.entityImpact)), SettingsManager.convertAlphaToFloat(SettingsManager.getAlphaFromSetting(SettingsManager.HIGHLIGHT_OPACITY.getValue())));    
                }
            }

            value = SettingsManager.OUTLINE_TARGETS.getValue();
            if(value != Option.State.DISABLED){
                if(value != Option.State.TARGET_IS_ENTITY && previewImpact.impact != null && previewImpact.impact.getType() == HitResult.Type.BLOCK  && previewImpact.impact instanceof BlockHitResult blockHitResult) {
                    BlockPos impactPos = blockHitResult.getBlockPos();
                    RenderUtils.renderBox(context, impactPos.getX(), impactPos.getY(), impactPos.getZ(), impactPos.getX()+1, impactPos.getY()+1, impactPos.getZ()+1, SettingsManager.convertColorToFloat(SettingsManager.getColorFromSetting(SettingsManager.OUTLINE_COLOR.getValue())), SettingsManager.convertAlphaToFloat(SettingsManager.getAlphaFromSetting(SettingsManager.OUTLINE_OPACITY.getValue())));
                }
                else if(previewImpact.entityImpact != null) {
                    AABB entityBoundingBox = previewImpact.entityImpact.getBoundingBox().inflate(previewImpact.entityImpact.getPickRadius());
                    RenderUtils.renderBox(context, entityBoundingBox.minX, entityBoundingBox.minY, entityBoundingBox.minZ, entityBoundingBox.maxX, entityBoundingBox.maxY, entityBoundingBox.maxZ, SettingsManager.convertColorToFloat(SettingsManager.getColorFromSetting(SettingsManager.OUTLINE_COLOR.getValue(), previewImpact.entityImpact)), SettingsManager.convertAlphaToFloat(SettingsManager.getAlphaFromSetting(SettingsManager.OUTLINE_OPACITY.getValue())));    
                }
            }
            int color = SettingsManager.getARGBColorFromSetting(SettingsManager.TRAJECTORY_COLOR.getValue(), SettingsManager.TRAJECTORY_OPACITY.getValue(), previewImpact.entityImpact);

            value = SettingsManager.SHOW_TRAJECTORY.getValue();
            if ((value == Option.State.TARGET_IS_ENTITY && previewImpact.entityImpact!=null) || value == Option.State.ENABLED) {
                renderTrajectory(context, previewImpact.trajectoryPoints, handToEyeDelta, color, previewImpact.hasHit);
            }
        }
    }

    private static Vec3 GetHandToEyeDelta(Player player, Vec3 offset, Vec3 startPos, Vec3 eye, int handMultiplier, float tickProgress) {

        if(ModCompat.isVivecraftLoaded()) return Vec3.ZERO;

        float yaw = (float) Math.toRadians(-player.getViewYRot(tickProgress));
        float pitch = (float) Math.toRadians(-player.getViewXRot(tickProgress));

        Vec3 forward = player.getViewVector(tickProgress);
        Vec3 up = new Vec3(-Math.sin(pitch) * Math.sin(yaw), Math.cos(pitch), -Math.sin(pitch) * Math.cos(yaw)).normalize();
        Vec3 right = forward.cross(up).normalize();

        if(client.gameRenderer.getMainCamera().isDetached()) offset = offset.scale(0);

        return right.scale(handMultiplier * offset.x).add(up.scale(offset.y)).add(forward.scale(offset.z)).add(eye.subtract(startPos));
    }

    private static void renderTrajectory(RenderLevelStageEvent context, List<Vec3> trajectoryPoints, Vec3 handToEyeDelta, int color, boolean hasHit) {

        VertexConsumer lineConsumer = Minecraft.getInstance().renderBuffers().bufferSource().getBuffer(RenderType.lines());
        Vec3 cam = client.gameRenderer.getMainCamera().getPosition();
        PoseStack poseStack = context.getPoseStack();
        poseStack.pushPose();
        poseStack.translate(-cam.x, -cam.y, -cam.z);

        for (int i = 0; i < trajectoryPoints.size()-1; i++) {
            Vec3 lerpedDelta = handToEyeDelta.scale((trajectoryPoints.size()-(i * 1.0))/trajectoryPoints.size());
            Vec3 nextLerpedDelta = handToEyeDelta.scale((trajectoryPoints.size()-(i+1 * 1.0))/trajectoryPoints.size());
            Vec3 pos = trajectoryPoints.get(i).add(lerpedDelta);
            Vec3 dir = (trajectoryPoints.get(i+1).add(nextLerpedDelta)).subtract(pos);
            if(SettingsManager.TRAJECTORY_STYLE.getValue() == Option.Style.DASHED){
                dir = dir.scale(0.5);
            }
            else if(SettingsManager.TRAJECTORY_STYLE.getValue() == Option.Style.DOTTED){
                dir = dir.scale(0.15);
            }
            Vector3f floatPos = new Vector3f((float) pos.x, (float) pos.y, (float) pos.z);

            RenderUtils.renderVector(poseStack, lineConsumer, floatPos, dir, color);
        }

        if (hasHit) {

            Vec3 pos = trajectoryPoints.getLast();

            double r = 0.1;
            double x = pos.x;
            double y = pos.y;
            double z = pos.z;

            Vector3f floatPos = new Vector3f((float) (x - r), (float) y, (float) z);
            Vec3 dir = new Vec3(2*r,0,0);
            RenderUtils.renderVector(poseStack, lineConsumer, floatPos, dir, color);

            floatPos = new Vector3f((float) x, (float) (y - r), (float) z);
            dir = new Vec3(0,2*r,0);
            RenderUtils.renderVector(poseStack, lineConsumer, floatPos, dir, color);

            floatPos = new Vector3f((float) x, (float) y, (float) (z - r));
            dir = new Vec3(0,0,2 * r);
            RenderUtils.renderVector(poseStack, lineConsumer, floatPos, dir, color);
        }

        poseStack.popPose();
    }

    private static PreviewImpact calculateTrajectory(Vec3 pos, Player player, ProjectileData projectileData, boolean canHitEntities) {
        Vec3 prevPos = pos;
        HitResult impact = null;
        Entity entityImpact = null;
        boolean hasHit = false;
        List<Vec3> trajectoryPoints = new ArrayList<>();
        double drag =  projectileData.drag;
        double gravity = projectileData.gravity;
        Vec3 vel = projectileData.initialVelocity.add(
            new Vec3(player.getDeltaMovement().x,
                player.onGround() ? 0.0 : player.getDeltaMovement().y,
                player.getDeltaMovement().z
            )
        );

        for (int i = 0; i < 200; i++) {
            trajectoryPoints.add(pos);
            
            for (PhysicsStep order : projectileData.order.steps()){
                if (order == PhysicsStep.POSITION) pos = pos.add(vel);
                else if (order == PhysicsStep.DRAG) vel = vel.scale(drag);
                else if (order == PhysicsStep.GRAVITY) vel = vel.subtract(0, gravity, 0);
            }

            AABB box = new AABB(prevPos, pos).inflate(1.0);

            Entity closest = null;
            double closestDistance = 99999.0;
            Vec3 entityHitPos = null;

            if (canHitEntities){

                List<Entity> entities = client.level.getEntitiesOfClass(Entity.class, box, e -> !e.isSpectator() && e.isAlive() && !(e instanceof Projectile) && !(e instanceof ItemEntity) && !(e instanceof ExperienceOrb) && !(e instanceof EnderDragon) && !(e instanceof LocalPlayer));
                
                for (Entity entity : entities) {
                    AABB entityBox = entity.getBoundingBox().inflate(entity.getPickRadius());
                    Optional<Vec3> entityRaycastHit = entityBox.clip(prevPos, pos);

                    if (entityRaycastHit.isPresent()) {
                        double distance = prevPos.distanceToSqr(entityRaycastHit.get());
                        if (distance < closestDistance) {
                            entityHitPos = entityRaycastHit.get();
                            closest = entity;
                            closestDistance = distance;
                        }
                    }
                }
            }

            HitResult hit;
            if(projectileData.hasWaterCollision){
                hit = player.level().clip(
                new ClipContext(prevPos, pos,
                    ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.WATER,
                    player)
                );
            }
            else{
                hit = player.level().clip(
                new ClipContext(prevPos, pos,
                    ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE,
                    player)
                );
                if (hit.getType() == HitResult.Type.MISS && player.level().clip(new ClipContext(prevPos, pos,
                ClipContext.Block.COLLIDER,
                ClipContext.Fluid.WATER,
                player)).getType() != HitResult.Type.MISS) {
                    drag = projectileData.waterDrag;
                    gravity = projectileData.underwaterGravity;
                }
                else{
                    drag = projectileData.drag;
                    gravity = projectileData.gravity;
                }
            }

            if (hit.getType() != HitResult.Type.MISS && prevPos.distanceToSqr(hit.getLocation()) < closestDistance) {
                impact = hit;
                pos = hit.getLocation();
                trajectoryPoints.add(pos);
                hasHit = true;
                break;
            }

            if(entityHitPos != null){
                entityImpact = closest;
                pos = entityHitPos;
                trajectoryPoints.add(pos);
                hasHit = true;
                break;
            }

            if (pos.y < player.level().getMinBuildHeight() - 20) 
                break;

            prevPos = pos;
        }
        return new PreviewImpact(pos, impact, entityImpact, hasHit, trajectoryPoints);
    }

    public static boolean isEnabled() {
        return client.hasSingleplayerServer() || serverHasMod;
    }

    public static boolean isEnabled(ProjectileData projectileData) {
        return client.hasSingleplayerServer() || serverHasMod || projectileData.bypassAntiCheat;
    }

    public static float getTickProgress(){
        return Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
    }

    public static InteractionHand getInteractionHand(){
        return interactionHand;
    }

    private static void registerKeyMappings(RegisterKeyMappingsEvent event) {
        itemDropKey = new KeyMapping(
                "ptp.key.item_drop_trajectory",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_B,
                "key.category.ptp.ptp"
        );
        event.register(itemDropKey);

        toggleKey = new KeyMapping(
                "ptp.key.toggle",
                InputConstants.Type.KEYSYM,
                InputConstants.UNKNOWN.getValue(),
                "key.category.ptp.ptp"
        );
        event.register(toggleKey);
    }
}
