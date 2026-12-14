package fr.madu59.ptp.util;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

import fr.madu59.ptp.config.SettingsManager;

public class PlayerUtils {
    public static List<Player> getPlayers(){
        List<Player> players = new ArrayList<>();
        Minecraft client = Minecraft.getInstance();

        players.add(client.player);
        if(client.level == null) return players;

        if(client.player != null && client.player.isSpectator()){
            String name = client.getConnection() != null ? client.getConnection().getLocalGameProfile().name() : "null";
            for(Entity entity : client.level.entitiesForRendering()){
                if(entity instanceof Player player && (SettingsManager.ENABLE_OTHER_PLAYERS_TRAJECTORIES_IN_SPECTATOR.getValue() || (player.getName().getString().equals(name)))){
                    players.add(player);
                }
            }
        }
        return players;
    }
}
