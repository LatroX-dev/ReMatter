package dev.latrox.rematter.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.latrox.rematter.client.anim.AnimClock;
import dev.latrox.rematter.client.anim.CrankMotion;
import dev.latrox.rematter.client.anim.MachineMotions;
import dev.latrox.rematter.client.anim.MovingBoxes;
import dev.latrox.rematter.client.anim.RendererParts;
import dev.latrox.rematter.client.anim.WorkEnvelope;
import dev.latrox.rematter.content.*;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.sprite.SpriteGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;

/** Block-atlas mechanisms driven by one monotonic client clock, independent of recipe batch boundaries. */
public final class MachineRenderer implements BlockEntityRenderer<MachineBlockEntity,MachineRenderState> {
    public static final ModelLayerLocation LAYER=new ModelLayerLocation(Identifier.fromNamespaceAndPath("rematter","mechanisms"),"main");
    private static final String[] SPRITES={"bench_metal","entity/effect_light","chemical_processor_columns_liquid","chemical_processor_columns_liquid_active","chemical_processor_columns_glass","chemical_processor_columns_shuttle"};
    private static final int METAL=0,MASK=1,LIQUID=2,LIQUID_ACTIVE=3,GLASS=4,SHUTTLE=5;
    public enum WaitingLight { BLUE_BREATH, OFF }
    public static final WaitingLight WAITING_LIGHT=WaitingLight.BLUE_BREATH;
    public enum IndustrialField { GIMBAL, PLATES }
    public static final IndustrialField INDUSTRIAL_FIELD=IndustrialField.GIMBAL;
    public enum ScanHead { RING, SHEET }
    public static final ScanHead SCAN_HEAD=ScanHead.RING;
    private final Map<MachineBlockEntity,Motion> motions=new WeakHashMap<>();
    private final ItemModelResolver resolver;
    private final SpriteGetter spriteGetter;
    private @Nullable SpriteUv atlas,driveAtlas;
    private final BlockPos.MutableBlockPos front=new BlockPos.MutableBlockPos();
    public MachineRenderer(BlockEntityRendererProvider.Context context){resolver=context.itemModelResolver();spriteGetter=context.sprites();}
    public static LayerDefinition createLayer(){return LayerDefinition.create(new MeshDefinition(),16,16);}
    enum Detail {
        NONE, ITEMS, CELLS, MECHANISM;
        static Detail of(MachineKind kind){return switch(kind){
            case TERMINAL,NETWORK_INTERFACE,PRIMAL_CONVERTER,CRYSTAL_GENERATOR,INDUSTRIAL_CRYSTAL_GENERATOR,THERMAL_GRADIENT_GENERATOR,PHOTOVOLTAIC_GENERATOR,ENERGY_MATRIX -> NONE;
            case REACTOR,ATMOSPHERIC_COLLECTOR,DEEP_EXTRACTOR,TRANSMUTATION_REACTOR,PRIMAL_REACTOR,ENERGY_REACTOR,WIND_GENERATOR,RESONANCE_GENERATOR -> MECHANISM;
            case DRIVE -> CELLS;
            default -> ITEMS;
        };}
    }
    @Override public MachineRenderState createRenderState(){return new MachineRenderState();}
    @Override public int getViewDistance(){return 64;}
    @Override public boolean shouldRenderOffScreen(){return true;}
    @Override public boolean shouldRender(MachineBlockEntity machine,Vec3 camera){
        var detail=Detail.of(machine.kind());
        if(detail==Detail.NONE||IndustrialStructure.isIndustrial(machine.kind())&&!machine.industrialFormed())return false;
        if(detail==Detail.CELLS&&machine.visibleCellMask()==0)return false;
        return BlockEntityRenderer.super.shouldRender(machine,camera);
    }
    @Override public AABB getRenderBoundingBox(MachineBlockEntity machine){
        if(machine.kind()==MachineKind.WIND_GENERATOR){
            var p=machine.getBlockPos();
            return new AABB(p.getX()-2,p.getY(),p.getZ()-2,p.getX()+3,p.getY()+4.5,p.getZ()+3);
        }
        if(machine.kind()==MachineKind.RESONANCE_GENERATOR){
            var p=machine.getBlockPos();
            int r = dev.latrox.rematter.content.generation.PassiveGenerators.RESONANCE_MAX_RANGE + 1;
            return new AABB(p.getX()-r,p.getY()-r,p.getZ()-r,p.getX()+1+r,p.getY()+2+r,p.getZ()+1+r);
        }
        if(!IndustrialStructure.isIndustrial(machine.kind())||!machine.industrialFormed())return new AABB(machine.getBlockPos());
        var facing=machine.getBlockState().getValue(MachineBlock.FACING);
        var first=machine.getBlockPos().relative(facing.getClockWise(),-machine.industrialControllerColumn()).below();
        var last=first.relative(facing.getClockWise(),machine.industrialWidth()-1).relative(facing.getOpposite(),machine.industrialDepth()-1).above(machine.industrialHeight()-1);
        return new AABB(Math.min(first.getX(),last.getX()),Math.min(first.getY(),last.getY()),Math.min(first.getZ(),last.getZ()),Math.max(first.getX(),last.getX())+1,Math.max(first.getY(),last.getY())+1,Math.max(first.getZ(),last.getZ())+1);
    }
    @Override public void extractRenderState(MachineBlockEntity machine,MachineRenderState state,float partialTick,Vec3 cameraPosition,ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress){
        BlockEntityRenderer.super.extractRenderState(machine,state,partialTick,cameraPosition,breakProgress);
        state.kind=machine.kind();state.facing=machine.getBlockState().getValue(MachineBlock.FACING);state.active=machine.getBlockState().getValue(MachineBlock.ACTIVE);
        if(machine.getLevel() instanceof BlockAndTintGetter view)state.cardinal=view.cardinalLighting();
        state.sprites=null;state.moving.clear();
        var detail=Detail.of(state.kind);
        if(detail==Detail.CELLS){
            state.cellMask=machine.visibleCellMask();int tiers=0,statuses=0;
            for(int bay=0;bay<MachineCellAccess.DRIVE_BAYS;bay++){tiers|=Math.clamp(machine.visibleCellTier(bay),0,15)<<bay*4;statuses|=machine.visibleCellStatus(bay).ordinal()<<bay*3;}
            state.cellTiers=tiers;state.cellStatuses=statuses;
            state.frontLight=machine.getLevel()==null?state.lightCoords:LevelRenderer.getLightCoords(machine.getLevel(),front.setWithOffset(machine.getBlockPos(),state.facing));
            if(driveAtlas==null)driveAtlas=SpriteUv.resolve(spriteGetter,DriveBays.SPRITES);state.sprites=driveAtlas;return;
        }
        if(detail==Detail.NONE)return;
        state.clock=AnimClock.now(partialTick);state.hasProcess=machine.visualDuration()>0;
        var motion=motions.computeIfAbsent(machine,key->new Motion());
        // The envelope is shared with the machine's sound, which keeps it running while the machine is out of view.
        var work=MachineMotions.sample(machine,state.clock);
        state.phase=work.phase(period(state.kind));state.turns=work.turns();state.drive=work.drive();state.engage=work.engage();state.waiting=work.waiting();state.progress=work.progress();
        state.preparationStage=machine.preparationStage();state.preparationMixing=machine.preparationMixing();
        state.industrialWidth=machine.industrialWidth();state.industrialHeight=machine.industrialHeight();state.industrialDepth=machine.industrialDepth();state.industrialColumn=machine.industrialControllerColumn();
        state.matrixFill=machine.visualMatrixFill()/1000F;state.primalStability=machine.visualPrimalStability()/1000F;
        state.reactorFlux=machine.visualReactorFlux()/1000F;state.reactorCooled=machine.visualReactorCooled();
        state.passivePermille=machine.visualPassivePermille()/1000F;
        if(state.kind==MachineKind.WIND_GENERATOR){
            // 3 blades -> 120 deg per 32 work turns (1.60 s at tempo 1). +22.1 deg offset places a blade straight
            // down (180 deg) past the mast at t=0.506 s (mean 100 ms RMS peak of wind_turbine_cycle_1..3: 0.576/0.481/0.461 s).
            double windOffset = MachineMotions.windPhaseOffset(machine.getBlockPos());
            double angle = (22.1 + (state.turns - windOffset * 32.0) * (120.0 / 32.0)) % 360.0;
            state.rotorAngle=(float)(angle < 0.0 ? angle + 360.0 : angle);
            if(machine.getLevel()!=null){
                state.lightCoords=LevelRenderer.getLightCoords(machine.getLevel(),machine.getBlockPos().above(2).relative(state.facing));
            }
        }else if(state.kind==MachineKind.RESONANCE_GENERATOR&&machine.getLevel()!=null){
            var lvl = machine.getLevel();
            state.lightCoords=LevelRenderer.getLightCoords(lvl,machine.getBlockPos().above());
            // Phase-continuous angular integration so toggling working/active never snaps core or rings.
            double dt = Double.isNaN(motion.resonanceLastClock) ? 0.0 : Math.clamp(state.clock - motion.resonanceLastClock, 0.0, 5.0);
            motion.resonanceLastClock = state.clock;
            float resStrength = Math.max(state.drive, state.passivePermille * state.engage);
            boolean resWorking = state.active || resStrength > 0.05F;
            motion.resonanceCoreYaw = (motion.resonanceCoreYaw + dt * (resWorking ? (1.15 + (2.8 + 2.8 * state.passivePermille) * state.drive) : 0.35)) % 360.0;
            motion.resonanceOuterYaw = (motion.resonanceOuterYaw - dt * (resWorking ? (1.45 + 3.4 * state.drive) : 0.45)) % 360.0;
            motion.resonanceInnerYaw = (motion.resonanceInnerYaw + dt * (resWorking ? (1.95 + 4.4 * state.drive) : 0.50)) % 360.0;
            state.resonanceCoreYaw = (float) motion.resonanceCoreYaw;
            state.resonanceOuterYaw = (float) motion.resonanceOuterYaw;
            state.resonanceInnerYaw = (float) motion.resonanceInnerYaw;
            boolean voidSource = state.active && machine.visualResonanceVoid();
            state.resonanceVoidBeam = voidSource;
            if (!state.active || voidSource) {
                state.resonanceTargetCount = 0;
            } else {
                long nowTick = lvl.getGameTime();
                int eff = machine.visualResonanceUpgrades();
                int stagger = Math.floorMod((int) machine.getBlockPos().asLong(), 10);
                if (motion.resonanceScanTick == Long.MIN_VALUE || motion.resonanceUpgrades != eff
                        || (nowTick - motion.resonanceScanTick >= 10L && ((nowTick + stagger) % 10L == 0L || nowTick - motion.resonanceScanTick >= 19L))) {
                    motion.resonanceScanTick = nowTick;
                    motion.resonanceUpgrades = eff;
                    int range = dev.latrox.rematter.content.generation.PassiveGenerators.resonanceRange(eff);
                    int maxOres = dev.latrox.rematter.content.generation.PassiveGenerators.resonanceMaxOres(eff);
                    motion.resonanceOres = dev.latrox.rematter.content.generation.PassiveGenerators.findResonanceOres(lvl, machine.getBlockPos(), range, maxOres);
                }
                float[] targets = state.ensureResonanceTargets();
                int count = Math.min(motion.resonanceOres.size(), targets.length / 3);
                state.resonanceTargetCount = count;
                BlockPos base = machine.getBlockPos();
                for (int i = 0; i < count; i++) {
                    BlockPos ore = motion.resonanceOres.get(i);
                    int wx = ore.getX() - base.getX();
                    int wy = ore.getY() - base.getY();
                    int wz = ore.getZ() - base.getZ();
                    int lx, lz;
                    switch (state.facing) {
                        case SOUTH -> { lx = -wx; lz = -wz; }
                        case EAST -> { lx = wz; lz = -wx; }
                        case WEST -> { lx = -wz; lz = wx; }
                        default -> { lx = wx; lz = wz; }
                    }
                    targets[i * 3] = 8.0F + lx * 16.0F;
                    targets[i * 3 + 1] = 8.0F + wy * 16.0F;
                    targets[i * 3 + 2] = 8.0F + lz * 16.0F;
                }
            }
        } else {
            state.resonanceTargetCount = 0;
            state.resonanceVoidBeam = false;
        }
        if(IndustrialStructure.isIndustrial(state.kind)&&state.industrialWidth>0&&machine.getLevel()!=null){
            // Chamber hardware and its product are lit where they stand, not inside the opaque controller.
            var right=state.facing.getClockWise();var back=state.facing.getOpposite();var position=machine.getBlockPos();
            double x=state.industrialWidth/2.0-state.industrialColumn-.5,z=state.industrialDepth/2.0-.5;
            var focus=BlockPos.containing(position.getX()+.5+right.getStepX()*x+back.getStepX()*z,
                    position.getY()+state.industrialHeight/2.0-1,
                    position.getZ()+.5+right.getStepZ()*x+back.getStepZ()*z);
            state.lightCoords=LevelRenderer.getLightCoords(machine.getLevel(),focus);
        }
        if(atlas==null)atlas=SpriteUv.resolve(spriteGetter,SPRITES);
        state.moving.sprites=atlas;state.moving.cardinal=state.cardinal;state.moving.facing=state.facing;
        if(state.kind==MachineKind.HAND_PREPARATOR){
            state.handAngle=motion.crank.sample(state.clock,machine.visualCrankSequence());
        }
        geometry(state);
        if(detail!=Detail.ITEMS)return;
        int seed=(int)machine.getBlockPos().asLong();
        ItemStack[] items={machine.visibleInputItem(),machine.visibleSecondaryItem(),machine.visibleTertiaryItem(),machine.visibleOutputItem(),machine.visibleProcessInputItem(),machine.visibleProcessOutputItem()};
        ItemStackRenderState[] rendered=state.ensureItems();
        float[] scales=state.itemScales;
        for(int i=0;i<items.length;i++){
            var fade=motion.items[i];fade.sample(state.clock,items[i]);scales[i]=fade.scale;
            resolver.updateForTopItem(rendered[i],fade.shown,ItemDisplayContext.FIXED,machine.getLevel(),null,seed+i);
        }
    }
    private static double period(MachineKind kind){return switch(kind){case REACTOR -> 80;case ANALYZER -> 48;case PREPARATOR, DEEP_EXTRACTOR -> 24;case DECOMPOSER, WIND_GENERATOR -> 32;case SYNTHESIZER -> 40;default -> 64;};}
    private static void geometry(MachineRenderState s){
        var m=s.moving;float e=s.engage,p=s.phase,d=s.drive;
        int white=UiPalette.WHITE,lit=MovingBoxes.light(s.lightCoords,d),accent=UiPalette.machineAccent(s.kind);
        switch(s.kind){
            case REACTOR -> {
                if(!RendererParts.REACTOR_LIQUID_RENDERER)break;
                float flow=(float)Math.sin(p*Math.PI*2)*e;
                for(int side=0;side<2;side++){
                    var liquid=side==0?RendererParts.LIQUID_RIGHT:RendererParts.LIQUID_LEFT;
                    float top=9+(side==0?flow:-flow);
                    m.reactor(liquid.x0(),7,liquid.z0(),liquid.x1(),top,liquid.z1(),d>.001F?LIQUID_ACTIVE:LIQUID,UiPalette.brightness(d>.001F?.62F+.38F*d:1),lit,d);
                    m.reactor(liquid.x0(),top,liquid.z0(),liquid.x1(),10,liquid.z1(),GLASS,white,s.lightCoords,0);
                }
                add(m,RendererParts.SHUTTLE,-3*flow,0,0,SHUTTLE,UiPalette.brightness(.62F+.38F*d),lit);
            }
            case DECOMPOSER -> {
                float bite=bite(p)*e;
                var r=RendererParts.RAM_RIGHT;var l=RendererParts.RAM_LEFT;
                m.box(r.x0(),r.y0(),r.z0(),r.x1()+bite,r.y1(),r.z1(),METAL,MovingBoxes.ALL^MovingBoxes.WEST,white,s.lightCoords,0,0,0,null);
                m.box(l.x0()-bite,l.y0(),l.z0(),l.x1(),l.y1(),l.z1(),METAL,MovingBoxes.ALL^MovingBoxes.EAST,white,s.lightCoords,0,0,0,null);
            }
            case ANALYZER -> {
                float y=-4*(.5F-.5F*(float)Math.cos(p*Math.PI*2))*e;
                int tint=UiPalette.tint(accent,.35F);
                if(SCAN_HEAD==ScanHead.SHEET)m.box(5,10.5F+y,3.5F,11,11.5F+y,7.5F,MASK,tint,lit);
                else for(var a:new RendererParts.Part[]{RendererParts.SCAN_FRONT,RendererParts.SCAN_BACK,RendererParts.SCAN_RIGHT,RendererParts.SCAN_LEFT})add(m,a,0,y,0,MASK,tint,lit);
            }
            case PREPARATOR -> {
                var a=RendererParts.PESTLE;
                float down=s.preparationMixing?0:1.5F*press(p)*e;
                m.box(a.x0(),a.y0()-down,a.z0(),a.x1(),a.y1(),a.z1(),METAL,MovingBoxes.ALL^MovingBoxes.UP,white,s.lightCoords,0,0,0,null);
                if(s.preparationMixing&&e>.001F){var b=RendererParts.MIX_CHARGE;m.box(b.x0(),b.y0(),b.z0(),b.x1(),b.y0()+1.5F*e,b.z1(),MASK,UiPalette.multiply(accent,.62F+.38F*d),lit);}
            }
            case SYNTHESIZER -> {
                float h=3*(.15F+.85F*s.progress)*e;
                beam(s,8,10.5F,7.5F,8,6.3F+h,5.5F,e,accent,20);
            }
            case ATMOSPHERIC_COLLECTOR -> beam(s,8,14.5F,6,8,11.2F,6,e,accent,24);
            case DEEP_EXTRACTOR -> {
                var bit = RendererParts.BORE_BIT;
                float plunge = 2.0F * (.5F - .5F * (float) Math.cos(p * Math.PI * 2)) * e;
                m.box(bit.x0(), bit.y0() - plunge, bit.z0(), bit.x1(), bit.y1() - plunge, bit.z1(), METAL, MovingBoxes.ALL ^ MovingBoxes.UP, white, s.lightCoords, 0, 0, 0, null);
                beam(s, 8, 12.5F - plunge, 5.5F, 8, 5.2F, 5.5F, e, accent, 18);
            }
            case HAND_PREPARATOR -> {
                var q=new Quaternionf().rotationZ((float)Math.toRadians(s.handAngle));
                for(var a:new RendererParts.Part[]{RendererParts.HAND_ARM,RendererParts.HAND_GRIP})m.box(a.x0(),a.y0(),a.z0(),a.x1(),a.y1(),a.z1(),METAL,MovingBoxes.ALL,white,s.lightCoords,10.5F,11.5F,2.5F,q);
            }
            case WIND_GENERATOR -> windRotor(s);
            case RESONANCE_GENERATOR -> resonanceCore(s);
            case INDUSTRIAL_REACTOR, INDUSTRIAL_DECOMPOSER, INDUSTRIAL_SYNTHESIZER, INDUSTRIAL_PREPARATOR, TRANSMUTATION_REACTOR, PRIMAL_REACTOR, ENERGY_REACTOR -> field(s);
            default -> { }
        }
        if(!dev.latrox.rematter.content.IndustrialStructure.isIndustrial(s.kind)&&!s.kind.passiveGenerator()){
            var lamp=RendererParts.STATUS;float breath=.8F+.2F*(float)Math.sin(s.clock*Math.PI*2/60);
            int color=UiPalette.mix(UiPalette.multiply(UiPalette.WAITING_LIGHT,s.waiting*breath*(WAITING_LIGHT==WaitingLight.BLUE_BREATH?1:0)),accent,d);
            m.box(lamp.x0(),lamp.y0(),lamp.z0(),lamp.x1(),lamp.y1(),lamp.z1(),MASK,MovingBoxes.ALL^MovingBoxes.SOUTH,color,MovingBoxes.light(s.lightCoords,Math.max(d,s.waiting)),0,0,0,null);
        }
    }
    private static void windRotor(MachineRenderState s){
        var m=s.moving;
        float cx=8F,cy=43F,cz=-2.5F;
        int steel=UiPalette.MOTION_STEEL;
        int bladeCol=UiPalette.tint(steel,.32F);
        int mint=UiPalette.machineAccent(MachineKind.WIND_GENERATOR);
        int tipCol=UiPalette.multiply(mint,.62F+.38F*s.drive);
        int tipLight=MovingBoxes.light(s.lightCoords,s.drive*.75F);
        // Rotating drive shaft bridging nacelle front (z=2.0) to rotor hub in front clearance plane (cz=-2.5)
        var hubRot=new Quaternionf().rotationZ((float)Math.toRadians(s.rotorAngle));
        m.box(cx-1F,cy-1F,-1.5F,cx+1F,cy+1F,2F,METAL,MovingBoxes.ALL,steel,s.lightCoords,cx,cy,cz,hubRot);
        // Central rotor hub & Mint aerodynamic spinner cap (strictly inside front 3x3 block plane)
        m.box(cx-1.5F,cy-1.5F,cz-1.5F,cx+1.5F,cy+1.5F,cz+1.5F,METAL,MovingBoxes.ALL,steel,s.lightCoords,cx,cy,cz,hubRot);
        m.box(cx-1F,cy-1F,cz-2.5F,cx+1F,cy+1F,cz-1.5F,MASK,MovingBoxes.ALL,tipCol,tipLight,cx,cy,cz,hubRot);
        // Three 3D aerofoil blades spaced 120 degrees apart (2.5-block rotor diameter, 100% inside 3x3 clearance plane)
        for(int i=0;i<3;i++){
            float angle=s.rotorAngle+i*120F;
            var q=new Quaternionf().rotateZ((float)Math.toRadians(angle)).rotateY((float)Math.toRadians(14F));
            // Root spar
            m.box(cx-1F,cy+1F,cz-.5F,cx+1F,cy+6F,cz+.5F,METAL,MovingBoxes.ALL,steel,s.lightCoords,cx,cy,cz,q);
            // Main aerofoil blade
            m.box(cx-1.25F,cy+6F,cz-.4F,cx+1.25F,cy+15.5F,cz+.4F,METAL,MovingBoxes.ALL,bladeCol,s.lightCoords,cx,cy,cz,q);
            // Mint safety/identity tip
            m.box(cx-1F,cy+15.5F,cz-.4F,cx+1F,cy+20F,cz+.4F,MASK,MovingBoxes.ALL,tipCol,tipLight,cx,cy,cz,q);
        }
    }
    private static void resonanceCore(MachineRenderState s){
        var m=s.moving;
        float e=s.engage,d=s.drive;
        float strength=Math.max(d,s.passivePermille*e);
        boolean working = s.active || strength > 0.05F;
        float cx=8F,cz=8F;
        float bob=.95F*(float)Math.sin(s.clock*Math.PI*2/48.0)*(.28F+.72F*Math.max(e, working ? 0.65F : 0F));
        // Centered cleanly in the open upper cage (y=16..29 below crown y=29..32)
        float cy=22.5F+bob;
        float yaw=s.resonanceCoreYaw;
        int violet=UiPalette.VIOLET;
        int coreCol=UiPalette.multiply(UiPalette.mix(violet,UiPalette.PRIMAL_LIGHT,.42F*strength),.52F+.48F*strength);
        int coreLight=MovingBoxes.light(s.lightCoords,Math.max(.35F,strength));
        var coreQ=new Quaternionf().rotationZYX((float)Math.PI/4F,(float)Math.PI/4F,(float)Math.toRadians(yaw));
        float half=1.55F+.35F*strength;
        m.box(cx-half,cy-half,cz-half,cx+half,cy+half,cz+half,MASK,MovingBoxes.ALL,coreCol,coreLight,cx,cy,cz,coreQ);
        // Outer counter-rotating Ember harmonic collector ring suspended clear of both core and all 4 corner cage struts
        float ringYaw=s.resonanceOuterYaw;
        var ringQ=new Quaternionf().rotateX((float)Math.toRadians(28F)).rotateY((float)Math.toRadians(ringYaw));
        int ringCol=UiPalette.multiply(UiPalette.EMBER,.48F+.52F*strength);
        int ringLight=MovingBoxes.light(s.lightCoords,Math.max(.20F,strength*.90F));
        float r=3.95F,bw=.65F,t=.42F;
        m.box(cx-r,cy-t,cz-r,cx+r,cy+t,cz-r+bw,MASK,MovingBoxes.ALL,ringCol,ringLight,cx,cy,cz,ringQ);
        m.box(cx-r,cy-t,cz+r-bw,cx+r,cy+t,cz+r,MASK,MovingBoxes.ALL,ringCol,ringLight,cx,cy,cz,ringQ);
        m.box(cx-r,cy-t,cz-r+bw,cx-r+bw,cy+t,cz+r-bw,MASK,MovingBoxes.ALL,ringCol,ringLight,cx,cy,cz,ringQ);
        m.box(cx+r-bw,cy-t,cz-r+bw,cx+r,cy+t,cz+r-bw,MASK,MovingBoxes.ALL,ringCol,ringLight,cx,cy,cz,ringQ);
        // Inner orthogonal Violet resonance gimbal ring (speeds up clearly when actively harvesting)
        float innerYaw=s.resonanceInnerYaw;
        var innerQ=new Quaternionf().rotateZ((float)Math.toRadians(-34F)).rotateY((float)Math.toRadians(innerYaw));
        int innerCol=UiPalette.multiply(UiPalette.mix(violet,UiPalette.PRIMAL_LIGHT,.25F),.45F+.55F*strength);
        float ir=2.95F,ibw=.50F,it=.34F;
        m.box(cx-ir,cy-it,cz-ir,cx+ir,cy+it,cz-ir+ibw,MASK,MovingBoxes.ALL,innerCol,coreLight,cx,cy,cz,innerQ);
        m.box(cx-ir,cy-it,cz+ir-ibw,cx+ir,cy+it,cz+ir,MASK,MovingBoxes.ALL,innerCol,coreLight,cx,cy,cz,innerQ);
        m.box(cx-ir,cy-it,cz-ir+ibw,cx-ir+ibw,cy+it,cz+ir-ibw,MASK,MovingBoxes.ALL,innerCol,coreLight,cx,cy,cz,innerQ);
        m.box(cx+ir-ibw,cy-it,cz-ir+ibw,cx+ir,cy+it,cz+ir-ibw,MASK,MovingBoxes.ALL,innerCol,coreLight,cx,cy,cz,innerQ);
        // Live vertical induction column + rising pulses between pedestal emitter (y=16) and crown (y=29)
        if (working) {
            float beamStrength = Math.max(0.45F, strength);
            int beamLight = MovingBoxes.light(s.lightCoords, beamStrength);
            int colTint = UiPalette.multiply(UiPalette.mix(violet, UiPalette.PRIMAL_LIGHT, .30F), .55F + .45F * beamStrength);
            m.beam(cx, 16.0F, cz, cx, 29.0F, cz, 0.85F, MASK, colTint, beamLight);
            for (int i = 0; i < 2; i++) {
                float u = (float) ((s.clock / 22.0 + i * 0.5) % 1.0);
                float py = 16.5F + 12.0F * u;
                float fade = WorkEnvelope.ease(u / 0.15) * WorkEnvelope.ease((1.0 - u) / 0.15);
                float mw = 0.72F * fade;
                m.box(cx - mw, py - mw, cz - mw, cx + mw, py + mw, cz + mw, MASK, UiPalette.tint(violet, .50F), beamLight);
            }
            // Live 3D harmonic tether beams from every Primal Ore within 4-block range directly into the floating core!
            float[] resTargets = s.resonanceTargets;
            if (resTargets != null) {
                for (int i = 0; i < s.resonanceTargetCount; i++) {
                    float tx = resTargets[i * 3];
                    float ty = resTargets[i * 3 + 1];
                    float tz = resTargets[i * 3 + 2];
                    int tetherCol = UiPalette.multiply(UiPalette.mix(violet, UiPalette.PRIMAL_LIGHT, .25F), .55F + .45F * beamStrength);
                    m.beam(tx, ty, tz, cx, cy, cz, 0.72F, MASK, tetherCol, beamLight);
                    // Two glowing energy motes traveling from the Primal Ore block straight into the core
                    for (int k = 0; k < 2; k++) {
                        float u = (float) ((s.clock / 28.0 + i * 0.19 + k * 0.5) % 1.0);
                        float px = tx + (cx - tx) * u;
                        float py = ty + (cy - ty) * u;
                        float pz = tz + (cz - tz) * u;
                        float fade = WorkEnvelope.ease(u / 0.14) * WorkEnvelope.ease((1.0 - u) / 0.14);
                        float mw = 0.78F * fade;
                        int moteCol = (k == 0) ? UiPalette.tint(violet, .52F) : UiPalette.tint(UiPalette.EMBER, .38F);
                        m.box(px - mw, py - mw, pz - mw, px + mw, py + mw, pz + mw, MASK, moteCol, beamLight);
                    }
                }
            }
            // End Void siphon beam rising from below when harvesting open End Void
            if (s.resonanceVoidBeam) {
                int voidCol = UiPalette.multiply(UiPalette.mix(violet, UiPalette.PRIMAL_LIGHT, .35F), .60F + .40F * beamStrength);
                m.beam(cx, -24.0F, cz, cx, 0.0F, cz, 1.15F, MASK, voidCol, beamLight);
                for (int k = 0; k < 3; k++) {
                    float u = (float) ((s.clock / 30.0 + k / 3.0) % 1.0);
                    float py = -24.0F + 24.0F * u;
                    float fade = WorkEnvelope.ease(u / 0.14) * WorkEnvelope.ease((1.0 - u) / 0.14);
                    float mw = 0.90F * fade;
                    m.box(cx - mw, py - mw, cz - mw, cx + mw, py + mw, cz + mw, MASK, UiPalette.tint(violet, .55F), beamLight);
                }
            }
        }
    }
    private static void field(MachineRenderState s){
        int interior=s.industrialHeight-2;if(interior<2)return;
        boolean odd=(s.industrialWidth&1)==1&&(s.industrialDepth&1)==1;
        float x=(s.industrialWidth/2F-s.industrialColumn)*16,y=(s.industrialHeight/2F-1)*16,z=s.industrialDepth/2F*16;
        float scale=interior>=3?Math.clamp(Math.min(Math.min(s.industrialWidth-2,s.industrialDepth-2),s.industrialHeight-4),1,2.5F):1;
        boolean reactor=dev.latrox.rematter.content.IndustrialStructure.usesReactorModules(s.kind);
        if(INDUSTRIAL_FIELD==IndustrialField.PLATES){
            if(interior<3)return;
            for(int i=0;i<4;i++){float p=(float)((s.turns/64+i*.25)%1),a=WorkEnvelope.ease(p/.15)*WorkEnvelope.ease((1-p)/.15)*s.engage;
                if(a>.001F)s.moving.box(x-2.5F*a,y-5+10*p,z-2.5F*a,x+2.5F*a,y-4+10*p,z+2.5F*a,MASK,UiPalette.machineAccent(s.kind),MovingBoxes.light(s.lightCoords,s.drive));}
            return;
        }
        if(interior>=3||odd)ring(s,x,y,z,scale,false,reactor?(interior>=3?25:15):(interior>=3?10:0),(float)((s.turns*1.8)%360));
        ring(s,x,y,z,scale,true,reactor&&interior>=3?50:0,(float)((s.turns*-3)%360));
        if(s.kind==MachineKind.PRIMAL_REACTOR&&interior>=3){
            // Third high-energy prismatic gimbal ring + orbiting singularity motes scaled by live Stability.
            float stab = Math.clamp(s.primalStability, 0F, 1F);
            float glow = Math.max(s.drive, .25F + .75F * stab);
            int spectrum = UiPalette.primalSpectrum((float)(s.clock / (72.0 - 24.0 * stab)));
            var parts = new RendererParts.Part[]{RendererParts.FIELD_INNER_FRONT,RendererParts.FIELD_INNER_BACK,RendererParts.FIELD_INNER_RIGHT,RendererParts.FIELD_INNER_LEFT};
            var q = new Quaternionf().rotateZ((float)Math.toRadians(72)).rotateY((float)Math.toRadians((s.turns * (4.5 + 3.0 * stab)) % 360));
            for(var a:parts)s.moving.box(x+a.x0()*scale*.85F,y+a.y0()*scale*.85F,z+a.z0()*scale*.85F,x+a.x1()*scale*.85F,y+a.y1()*scale*.85F,z+a.z1()*scale*.85F,MASK,MovingBoxes.ALL,UiPalette.multiply(spectrum,.55F+.45F*glow),MovingBoxes.light(s.lightCoords,glow),x,y,z,q);
            for(int i=0;i<4;i++){
                double ang = (s.turns * (0.08 + 0.06 * stab) + i * Math.PI / 2.0);
                float r = (3.3F + 0.6F * stab) * scale;
                float mx = x + (float)Math.cos(ang) * r, mz = z + (float)Math.sin(ang) * r;
                float my = y + (float)Math.sin(ang * 2.0) * 1.4F * scale;
                int moteCol = UiPalette.primalSpectrum((float)(s.clock / 64.0 + i * 0.25));
                float w = (.55F + .35F * stab) * (.65F + .35F * glow);
                s.moving.box(mx-w,my-w,mz-w,mx+w,my+w,mz+w,MASK,UiPalette.tint(moteCol,.35F),MovingBoxes.light(s.lightCoords,glow));
            }
        }
        if(s.kind==MachineKind.ENERGY_REACTOR&&interior>=3){
            // Counter-rotating induction containment ring (Blue dry, Teal/Cyan shimmer when Coolant Overdrive active).
            float flux = Math.clamp(s.reactorFlux, 0F, 1F);
            float glow = Math.max(s.drive, .2F + .8F * flux);
            int ringColor = s.reactorCooled ? UiPalette.ACCENT : UiPalette.PORT_ENERGY_INPUT;
            var parts = new RendererParts.Part[]{RendererParts.FIELD_INNER_FRONT,RendererParts.FIELD_INNER_BACK,RendererParts.FIELD_INNER_RIGHT,RendererParts.FIELD_INNER_LEFT};
            var q = new Quaternionf().rotateZ((float)Math.toRadians(-55)).rotateY((float)Math.toRadians((s.turns * (2.6 + 2.8 * flux)) % 360));
            for(var a:parts)s.moving.box(x+a.x0()*scale*.88F,y+a.y0()*scale*.88F,z+a.z0()*scale*.88F,x+a.x1()*scale*.88F,y+a.y1()*scale*.88F,z+a.z1()*scale*.88F,MASK,MovingBoxes.ALL,UiPalette.multiply(ringColor,.55F+.45F*glow),MovingBoxes.light(s.lightCoords,glow),x,y,z,q);
        }
        if(reactor&&interior>=3){var a=RendererParts.FIELD_CORE;
            int coreColor = s.kind == MachineKind.PRIMAL_REACTOR
                    ? UiPalette.tint(UiPalette.primalSpectrum((float)(s.clock / 48.0)), .65F)
                    : s.kind == MachineKind.ENERGY_REACTOR
                    ? UiPalette.mix(UiPalette.EMBER, UiPalette.AMBER, .25F + .65F * Math.clamp(s.reactorFlux, 0F, 1F))
                    : s.kind == MachineKind.TRANSMUTATION_REACTOR
                    ? UiPalette.tint(UiPalette.EMBER, .35F)
                    : UiPalette.tint(UiPalette.machineAccent(s.kind), .45F);
            float coreScale = s.kind == MachineKind.PRIMAL_REACTOR ? scale * (0.95F + 0.45F * Math.clamp(s.primalStability, 0F, 1F))
                    : s.kind == MachineKind.ENERGY_REACTOR ? scale * (0.8F + 0.5F * Math.clamp(s.reactorFlux, 0F, 1F))
                    : scale;
            float coreGlow = s.kind == MachineKind.ENERGY_REACTOR ? Math.max(s.drive, .2F + .8F * Math.clamp(s.reactorFlux, 0F, 1F))
                    : s.kind == MachineKind.PRIMAL_REACTOR ? Math.max(s.drive, .2F + .8F * Math.clamp(s.primalStability, 0F, 1F))
                    : s.drive;
            s.moving.box(x+a.x0()*coreScale,y+a.y0()*coreScale,z+a.z0()*coreScale,x+a.x1()*coreScale,y+a.y1()*coreScale,z+a.z1()*coreScale,MASK,MovingBoxes.ALL,UiPalette.multiply(coreColor,.5F+.5F*coreGlow),MovingBoxes.light(s.lightCoords,coreGlow),x,y,z,new Quaternionf().rotationZYX((float)Math.PI/4,(float)Math.PI/4,(float)Math.toRadians((s.turns*2.5)%360)));}
    }
    private static void ring(MachineRenderState s,float x,float y,float z,float scale,boolean inner,float tilt,float yaw){
        var parts=inner?new RendererParts.Part[]{RendererParts.FIELD_INNER_FRONT,RendererParts.FIELD_INNER_BACK,RendererParts.FIELD_INNER_RIGHT,RendererParts.FIELD_INNER_LEFT}:new RendererParts.Part[]{RendererParts.FIELD_OUTER_FRONT,RendererParts.FIELD_OUTER_BACK,RendererParts.FIELD_OUTER_RIGHT,RendererParts.FIELD_OUTER_LEFT};
        var q=new Quaternionf();if(inner)q.rotateX((float)Math.toRadians(tilt));else q.rotateZ((float)Math.toRadians(tilt));q.rotateY((float)Math.toRadians(yaw));
        int innerColor = s.kind == MachineKind.PRIMAL_REACTOR ? UiPalette.primalSpectrum((float)(s.clock / 96.0 + 0.35)) : UiPalette.machineAccent(s.kind);
        for(var a:parts)s.moving.box(x+a.x0()*scale,y+a.y0()*scale,z+a.z0()*scale,x+a.x1()*scale,y+a.y1()*scale,z+a.z1()*scale,MASK,MovingBoxes.ALL,inner?UiPalette.multiply(innerColor,.5F+.5F*s.drive):UiPalette.MOTION_STEEL,inner?MovingBoxes.light(s.lightCoords,s.drive):s.lightCoords,x,y,z,q);
    }
    private static void beam(MachineRenderState s,float x,float y,float z,float X,float Y,float Z,float extent,int color,double period){
        if(extent<.001F)return;float d=s.drive;
        X=x+(X-x)*extent;Y=y+(Y-y)*extent;Z=z+(Z-z)*extent;
        s.moving.beam(x,y,z,X,Y,Z,1,MASK,UiPalette.multiply(color,.5F+.5F*d),MovingBoxes.light(s.lightCoords,d));
        for(int i=0;i<2;i++){
            float t=(float)((s.turns/period+i*.5)%1),fade=WorkEnvelope.ease(t/.125)*WorkEnvelope.ease((1-t)/.125);
            float px=x+(X-x)*t,py=y+(Y-y)*t,pz=z+(Z-z)*t,w=.75F*fade;
            s.moving.box(px-w,py-w,pz-w,px+w,py+w,pz+w,MASK,UiPalette.tint(color,.45F),MovingBoxes.light(s.lightCoords,d));
        }
    }
    private static void add(MovingBoxes m,RendererParts.Part p,float dx,float dy,float dz,int sprite,int color,int light){m.box(p.x0()+dx,p.y0()+dy,p.z0()+dz,p.x1()+dx,p.y1()+dy,p.z1()+dz,sprite,color,light);}
    public static float bite(float p){return p<.3F?WorkEnvelope.ease(p/.3):p<.4F?1:p<.75F?1-WorkEnvelope.ease((p-.4)/.35):0;}
    public static float press(float p){return p<.3F?(p/.3F)*(p/.3F):p<.4F?1:p<.8F?1-WorkEnvelope.ease((p-.4)/.4):0;}
    @Override public void submit(MachineRenderState s,PoseStack pose,SubmitNodeCollector collector,CameraRenderState camera){
        pose.pushPose();pose.translate(.5F,0,.5F);pose.mulPose(Axis.YP.rotationDegrees(180-s.facing.toYRot()));pose.translate(-.5F,0,-.5F);
        float p=s.progress,e=s.engage;
        var items=s.items;
        var scales=s.itemScales;
        if(items!=null&&scales!=null){
            var inputItem=items[0];
            var secondaryItem=items[1];
            var outputItem=items[3];
            var processInputItem=items[4];
            var processOutputItem=items[5];
            var source=processInputItem.isEmpty()?inputItem:processInputItem;
            switch(s.kind){
                case HAND_PREPARATOR -> {floatingItem(source,6,6.4F,5,2.5F*scales[processInputItem.isEmpty()?0:4],0,s,pose,collector);item(outputItem,6,8.15F,2.6F,4*scales[3],1.5F,2.5F,s,pose,collector);}
                case PREPARATOR -> {
                    if(s.preparationMixing){floatingItem(source,11,10.2F-1.2F*p,5,2.4F*(1-.5F*p)*scales[4],0,s,pose,collector);floatingItem(secondaryItem,10,10.7F,5,1.3F*scales[1],0,s,pose,collector);}
                    else item(source,5,6.05F,5.5F,2.4F*scales[processInputItem.isEmpty()?0:4],Math.min(2.4F,2.45F-1.5F*press(s.phase)*e),1.8F,s,pose,collector);
                    item(outputItem,8,6.15F,2.5F,3.5F*scales[3],1.5F,2.3F,s,pose,collector);
                }
                case ANALYZER -> fitted(inputItem,8,8.5F,5.5F,4.2F,4.2F,1.8F,scales[0],s,pose,collector);
                case DECOMPOSER -> {
                    float size=3*(1-.6F*p),gap=3-2*bite(s.phase)*e;
                    fitted(source,8,9.5F,5.5F,Math.min(size,gap),size,2.5F,scales[processInputItem.isEmpty()?0:4],s,pose,collector);
                }
                case SYNTHESIZER -> {
                    float h=3*(.15F+.85F*p)*e;
                    fitted(processOutputItem,8,6+h/2,5.5F,3,h,2.5F,scales[5],s,pose,collector);
                    item(outputItem,8,6.15F,2.5F,5*scales[3],2,2.7F,s,pose,collector);
                }
                case SINTER_FURNACE -> {
                    float size=3*(1-WorkEnvelope.ease((p-.85F)/.15F));
                    floatingItem(source,8,8.6F+.25F*(float)Math.sin(s.turns*Math.PI*2/64)*e,5.5F,size*scales[processInputItem.isEmpty()?0:4],0,s,pose,collector);
                    item(outputItem,8,6.15F,2.5F,5*scales[3],1.8F,2.5F,s,pose,collector);
                }
                case INDUSTRIAL_REACTOR, INDUSTRIAL_DECOMPOSER, INDUSTRIAL_SYNTHESIZER, INDUSTRIAL_PREPARATOR -> {
                    if(s.industrialHeight>=5){float x=(s.industrialWidth/2F-s.industrialColumn)*16,y=(s.industrialHeight/2F-1)*16,z=s.industrialDepth/2F*16;
                        float productSize=4,productHeight=3;
                        if(dev.latrox.rematter.content.IndustrialStructure.usesReactorModules(s.kind)){
                            float fieldScale=Math.clamp(Math.min(Math.min(s.industrialWidth-2,s.industrialDepth-2),s.industrialHeight-4),1,2.5F);
                            productSize=Math.min(4,2*fieldScale);
                            // A tilted core fits inside this sphere; reserve the full bob and half a pixel of air.
                            productHeight=(float)Math.sqrt(3)*fieldScale+productSize/2+1;
                        }
                        floatingItem(processOutputItem.isEmpty()?source:processOutputItem,x,y+productHeight+.5F*(float)Math.sin(s.turns*Math.PI*2/64)*e,z,productSize*e,0,s,pose,collector);}
                }
                default -> { }
            }
        }
        if(s.sprites!=null)collector.submitCustomGeometry(pose,RenderTypes.solidMovingBlock(),s);
        if(!s.moving.boxes().isEmpty())collector.submitCustomGeometry(pose,RenderTypes.solidMovingBlock(),s.moving);
        pose.popPose();
    }
    private static void fitted(ItemStackRenderState item,float x,float y,float z,float width,float height,float depth,float amount,MachineRenderState state,PoseStack pose,SubmitNodeCollector collector){
        if(item.isEmpty()||!Float.isFinite(amount)||!Float.isFinite(width)||!Float.isFinite(height)||!Float.isFinite(depth)||amount<.001F||width<.001F||height<.001F||depth<.001F)return;var b=item.getModelBoundingBox();
        if(!Double.isFinite(b.minX)||!Double.isFinite(b.minY)||!Double.isFinite(b.minZ)||!Double.isFinite(b.maxX)||!Double.isFinite(b.maxY)||!Double.isFinite(b.maxZ)||b.getXsize()<=0||b.getYsize()<=0||b.getZsize()<=0)return;
        double scale=Math.min(width/Math.max(.00001,b.getXsize()),Math.min(height/Math.max(.00001,b.getYsize()),depth/Math.max(.00001,b.getZsize())))*amount/16;
        pose.pushPose();pose.translate(x/16,y/16,z/16);pose.scale((float)scale,(float)scale,(float)scale);pose.translate(-(b.minX+b.maxX)/2,-(b.minY+b.maxY)/2,-(b.minZ+b.maxZ)/2);
        item.submit(pose,collector,state.lightCoords,OverlayTexture.NO_OVERLAY,0);pose.popPose();
    }
    private static void floatingItem(ItemStackRenderState item,float x,float y,float z,float size,float yaw,MachineRenderState state,PoseStack pose,SubmitNodeCollector collector){fitted(item,x,y,z,size,size,size,1,state,pose,collector);}
    private static final class Motion {
        final ShownItem[] items={new ShownItem(),new ShownItem(),new ShownItem(),new ShownItem(),new ShownItem(),new ShownItem()};
        final CrankMotion crank=new CrankMotion();
        long resonanceScanTick = Long.MIN_VALUE;
        int resonanceUpgrades = -1;
        java.util.List<BlockPos> resonanceOres = java.util.List.of();
        double resonanceLastClock = Double.NaN;
        double resonanceCoreYaw, resonanceOuterYaw, resonanceInnerYaw;
    }

    private static final class ShownItem {
        ItemStack shown=ItemStack.EMPTY,pending=ItemStack.EMPTY;float scale;double last=Double.NaN;
        void sample(double time,ItemStack item){
            double dt=Double.isNaN(last)?0:Math.clamp(time-last,0,5);last=time;
            pending=item;
            if(!ItemStack.isSameItemSameComponents(shown,pending)){
                scale=Math.max(0,scale-(float)dt/4);
                if(scale==0)shown=pending.copy();
            }else scale=Math.min(1,scale+(float)dt/6);
        }
    }
    /** Fit the resolved model, including its native fixed transform, onto a work surface. */
    private static void item(ItemStackRenderState item, float x, float surfaceY, float z,
            float width, float height, float depth, MachineRenderState state,
            PoseStack pose, SubmitNodeCollector collector) {
        if (item.isEmpty() || !Float.isFinite(width) || !Float.isFinite(height) || !Float.isFinite(depth) || width < .001F || height < .001F || depth < .001F) return;
        var bounds = item.getModelBoundingBox();
        // Laying the native fixed model flat turns local Z into vertical height.
        double sizeX = bounds.getXsize(), sizeY = bounds.getZsize(), sizeZ = bounds.getYsize();
        double extent = Math.max(sizeX, Math.max(sizeY, sizeZ));
        if (!Double.isFinite(extent) || extent <= 0 || !Double.isFinite(bounds.minX)
                || !Double.isFinite(bounds.minY) || !Double.isFinite(bounds.maxZ)) return;
        double scale = Math.min(width / Math.max(sizeX, 0.00001),
                Math.min(height / Math.max(sizeY, 0.00001), depth / Math.max(sizeZ, 0.00001))) / 16;
        pose.pushPose();
        pose.translate(x / 16, surfaceY / 16, z / 16);
        pose.scale((float) scale, (float) scale, (float) scale);
        pose.mulPose(Axis.XP.rotationDegrees(90));
        pose.translate(-(bounds.minX + sizeX / 2), -(bounds.minY + sizeZ / 2), -bounds.maxZ);
        item.submit(pose, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, 0);
        pose.popPose();
    }

}
