package fr.madu59.ptp;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.joml.Vector3f;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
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

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;

import fr.madu59.ptp.HandshakeNetworking.HANDSHAKE_C2SPayload;
import fr.madu59.ptp.HandshakeNetworking.HANDSHAKE_S2CPayload;
import fr.madu59.ptp.compat.ModCompat;
import fr.madu59.ptp.config.Option;
import fr.madu59.ptp.config.SettingsManager;
import fr.madu59.ptp.config.configscreen.PtpConfigScreen;
import fr.madu59.ptp.physics.PhysicsStep;
import fr.madu59.ptp.physics.PreviewImpact;
import fr.madu59.ptp.physics.ProjectileData;
import fr.madu59.ptp.registry.ProjectileRegistry;
import fr.madu59.ptp.util.PlayerUtils;
import fr.madu59.ptp.util.RenderUtils;

public class PtpClient implements ClientModInitializer {

    private static final Minecraft client = Minecraft.getInstance();
    public static final Logger LOGGER = LogManager.getLogger("ptpClient");
    private static boolean serverHasMod = false;
    private static KeyMapping itemDropKey;
    private static KeyMapping toggleKey;
    private static InteractionHand interactionHand = InteractionHand.MAIN_HAND;
    private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("ptp", "ptp"));


    @Override
    public void onInitializeClient() {
        PtpConfigScreen.registerCommand();
        ProjectileRegistry.init();
        registerKeyMappings();

        // Reset handshake state on join
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            serverHasMod = false;

            // Always enabled in singleplayer
            if (client.hasSingleplayerServer() || client.getCurrentServer().isLan()) {
                serverHasMod = true;
                return;
            }

            // Send handshake to server
            if(ClientPlayNetworking.canSend(HANDSHAKE_C2SPayload.ID)) {
                LOGGER.info("[PTP] Sending handshake to server...");
                ClientPlayNetworking.send(new HANDSHAKE_C2SPayload("Check if is installed on server"));
            }
            else{
                LOGGER.info("[PTP] Can't send handshake to server! Server mod might be too old or missing.");
            }
        });

        // Receive handshake reply
        ClientPlayNetworking.registerGlobalReceiver(HANDSHAKE_S2CPayload.ID,
            (payload, context) -> {
                LOGGER.info("[PTP] Received handshake from server!");
                serverHasMod = true;
        });
        
        LevelRenderEvents.AFTER_SOLID_FEATURES.register(PtpClient::renderTrajectories);

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (toggleKey.consumeClick()) {
                SettingsManager.SHOW_TRAJECTORY.setToNextValue();
            }
        });
    }

    public static void renderTrajectories(LevelRenderContext context) {
        for (Player player : PlayerUtils.getPlayers()){
            renderTrajectory(context, player);
        }
    }

    public static void renderTrajectory(LevelRenderContext context, Player player) {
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
    }

    private static void showItemTrajectory(LevelRenderContext context, Player player, ProjectileData projectileData, int handMultiplier) {
        if(!isEnabled(projectileData)) return;
        float tickProgress = getTickProgress();
        Vec3 eye = player.getEyePosition(tickProgress);
        Vec3 pos = projectileData.position == null? player.getEyePosition() : projectileData.position;
        Vec3 handToEyeDelta = GetHandToEyeDelta(player, projectileData.offset, pos, eye, handMultiplier, tickProgress);

        PreviewImpact previewImpact = calculateTrajectory(pos, player, projectileData, false);

        int color = SettingsManager.getARGBColorFromSetting(SettingsManager.TRAJECTORY_COLOR.getValue(), SettingsManager.TRAJECTORY_OPACITY.getValue(), null);

        renderTrajectory(context, previewImpact.trajectoryPoints, handToEyeDelta, color, previewImpact.hasHit);
    }

    private static void showProjectileTrajectory(LevelRenderContext context, Player player, List<ProjectileData> projectileDataList, int handMultiplier) {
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

        if(client.gameRenderer.mainCamera().isDetached()) offset = offset.scale(0);

        return right.scale(handMultiplier * offset.x).add(up.scale(offset.y)).add(forward.scale(offset.z)).add(eye.subtract(startPos));
    }

    private static void renderTrajectory(LevelRenderContext context, List<Vec3> trajectoryPoints, Vec3 handToEyeDelta, int color, boolean hasHit) {
        Vec3 cam = client.gameRenderer.mainCamera().position();
        PoseStack matrices = context.poseStack();
        RenderType renderType = RenderTypes.LINES;
        matrices.pushPose();
        matrices.translate(-cam.x, -cam.y, -cam.z);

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

            RenderUtils.renderVector(context, matrices, renderType, floatPos, dir, color);
        }

        if (hasHit) {

            Vec3 pos = trajectoryPoints.getLast();

            double r = 0.1;
            double x = pos.x;
            double y = pos.y;
            double z = pos.z;

            Vector3f floatPos = new Vector3f((float) (x - r), (float) y, (float) z);
            Vec3 dir = new Vec3(2*r,0,0);
            RenderUtils.renderVector(context, matrices, renderType, floatPos, dir, color);

            floatPos = new Vector3f((float) x, (float) (y - r), (float) z);
            dir = new Vec3(0,2*r,0);
            RenderUtils.renderVector(context, matrices, renderType, floatPos, dir, color);

            floatPos = new Vector3f((float) x, (float) y, (float) (z - r));
            dir = new Vec3(0,0,2 * r);
            RenderUtils.renderVector(context, matrices, renderType, floatPos, dir, color);
        }

        matrices.popPose();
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

            if (pos.y < player.level().getMinY() - 120) 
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
        return Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
    }

    public static InteractionHand getInteractionHand(){
        return interactionHand;
    }

    private static void registerKeyMappings() {
        itemDropKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "ptp.key.item_drop_trajectory",
            InputConstants.Type.KEYBOARD,
            InputConstants.KEYCODE_B,
            CATEGORY
        ));
        toggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "ptp.key.toggle",
            InputConstants.Type.KEYBOARD,
            InputConstants.UNKNOWN.getValue(),
            CATEGORY
        ));
    }
}
