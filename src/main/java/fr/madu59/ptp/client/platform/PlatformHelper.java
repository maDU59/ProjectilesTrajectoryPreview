package fr.madu59.ptp.client.platform;

import java.nio.file.Path;

import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.FMLPaths;

public class PlatformHelper {

    public static String getPlatformName(){
        return "Neoforge";
    }
    
    public static boolean isModLoaded(String modId){
        return FMLLoader.getLoadingModList().getModFileById(modId) != null;
    }

    public static Path getConfigDir(){
        return FMLPaths.CONFIGDIR.get();
    }
}
