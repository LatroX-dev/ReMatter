package dev.latrox.rematter.network;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.MachineMenu;
import dev.latrox.rematter.content.MachineRunState;
import dev.latrox.rematter.content.MachineSnapshot;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** A request names only an action and selection; prices, permissions and results are resolved by the server. */
public record MachineActionPayload(int containerId,Action action,String target,long amount) implements CustomPacketPayload {
    public enum Action {
        LOAD_PRIMAL,
        CONVERT_SELECT,
        CONVERT_START,
        CONVERT_CANCEL,
        DERIVE,
        DISCOVER,
        RESEARCH_RESUME,
        RESEARCH_PAUSE,
        RESEARCH_REFUND,
        ASSAY,
        BLUEPRINT_STEP_UP,
        BLUEPRINT_STEP_DOWN,
        BLUEPRINT_RESET,
        BLUEPRINT_BUILD,
        TOGGLE_MATRIX_OUTPUT,
        SET_REACTOR_FUEL_MODE,
        SET_REACTOR_MATTER_FILTER,
        SET_REACTOR_COOLANT_MODE,
        TOGGLE_REACTOR_NET_PRIMAL,
        SET_LEACHING_MODE,
        SET_CUSTOM_NAME,
        RESEARCH_SETTLE,
        QUEUE_BATCHES
    }
    public static final Type<MachineActionPayload> TYPE=new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID,"machine_action"));
    private static int targetLimit(Action action) {
        return action == Action.QUEUE_BATCHES ? MachineSnapshot.MAX_CHOICE_ID_LENGTH : 512;
    }

    public MachineActionPayload {
        if (action == null || target == null || target.length() > targetLimit(action) || amount < 0 || amount > 256000
                || action == Action.QUEUE_BATCHES && (target.isBlank() || amount < 1 || amount > MachineRunState.MAX_QUEUED_BATCHES)) {
            throw new IllegalArgumentException("Invalid machine action");
        }
    }
    public static final StreamCodec<RegistryFriendlyByteBuf,MachineActionPayload> CODEC=new StreamCodec<>(){
        public MachineActionPayload decode(RegistryFriendlyByteBuf b) {
            int container = b.readVarInt();
            var action = b.readEnum(Action.class);
            return new MachineActionPayload(container, action, b.readUtf(targetLimit(action)), b.readVarLong());
        }
        public void encode(RegistryFriendlyByteBuf b, MachineActionPayload p) {
            b.writeVarInt(p.containerId);
            b.writeEnum(p.action);
            b.writeUtf(p.target, targetLimit(p.action));
            b.writeVarLong(p.amount);
        }
    };
    public static void register(RegisterPayloadHandlersEvent event){
        var registrar=event.registrar("2");
        registrar.playToServer(TYPE,CODEC,(p,c)->{if(c.player() instanceof ServerPlayer player&&player.containerMenu instanceof MachineMenu menu&&menu.containerId==p.containerId)menu.extendedAction(player,p);});
        registrar.playToClient(MachineExtraPayload.TYPE,MachineExtraPayload.CODEC,(p,c)->{if(c.player().containerMenu instanceof MachineMenu menu&&menu.containerId==p.containerId())menu.acceptExtras(p);});
    }
    public Type<MachineActionPayload> type(){return TYPE;}
}
