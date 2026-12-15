package dev.latrox.rematter.content.preparation;

import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.network.connection.ConnectionType;

/** Uses NeoForge's native recipe synchronization, after validating bounded preparation data. */
final class PreparationCatalog {
    static final int MAX_BYTES=512*1024;
    private PreparationCatalog(){}
    static boolean fitsSyncBudget(List<PreparationRecipes.Entry> entries, RegistryAccess access){
        var buffer=new RegistryFriendlyByteBuf(Unpooled.buffer(256,MAX_BYTES),access, ConnectionType.OTHER);
        try {
            buffer.writeVarInt(entries.size());
            for(var entry:entries){buffer.writeUtf(entry.id().toString(),512);PreparationRecipe.STREAM_CODEC.encode(buffer,entry.recipe());}
            return true;
        } catch(IndexOutOfBoundsException oversized) {
            return false;
        } finally {buffer.release();}
    }
    static void sync(OnDatapackSyncEvent event){
        var level=event.getPlayerList().getServer().overworld();
        var catalogue=PreparationRecipes.serverCatalogue(level);
        if(!catalogue.valid())return;
        event.sendRecipes(PreparationRecipes.TYPE.get());
    }
}
