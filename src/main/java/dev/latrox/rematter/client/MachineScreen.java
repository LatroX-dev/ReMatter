package dev.latrox.rematter.client;

import static dev.latrox.rematter.client.MachineReadout.name;
import static dev.latrox.rematter.client.MachineReadout.number;
import static dev.latrox.rematter.client.MachineReadout.tr;
import static dev.latrox.rematter.client.MachineReadout.ui;
import static dev.latrox.rematter.client.UiPalette.ACCENT;
import static dev.latrox.rematter.client.UiPalette.BORDER;
import static dev.latrox.rematter.client.UiPalette.GAS;
import static dev.latrox.rematter.client.UiPalette.GHOST;
import static dev.latrox.rematter.client.UiPalette.HIGHLIGHT;
import static dev.latrox.rematter.client.UiPalette.LIQUID;
import static dev.latrox.rematter.client.UiPalette.MUTED;
import static dev.latrox.rematter.client.UiPalette.PRESSURE_GHOST;
import static dev.latrox.rematter.client.UiPalette.PRIMAL;
import static dev.latrox.rematter.client.UiPalette.PRIMAL_GHOST;
import static dev.latrox.rematter.client.UiPalette.PRIMAL_LIGHT;
import static dev.latrox.rematter.client.UiPalette.SLOT_EDGE;
import static dev.latrox.rematter.client.UiPalette.TEXT;
import static dev.latrox.rematter.client.UiPalette.UPGRADE;
import static dev.latrox.rematter.client.UiPalette.WARNING;
import static dev.latrox.rematter.client.UiPalette.machineAccent;
import static dev.latrox.rematter.client.UiPalette.tint;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.client.ui.ScrollBar;
import dev.latrox.rematter.client.ui.ScrollModel;
import dev.latrox.rematter.content.CustomNames;
import dev.latrox.rematter.content.IndustrialStructure;
import dev.latrox.rematter.content.MachineCellAccess;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.MachineMenu;
import dev.latrox.rematter.content.MachineSnapshot;
import dev.latrox.rematter.content.OreProcessing;
import dev.latrox.rematter.content.PressurizedCanisterData;
import dev.latrox.rematter.content.PressurizedCanisterItem;
import dev.latrox.rematter.content.PrimalReactorRecipes;
import dev.latrox.rematter.content.StockQuery;
import dev.latrox.rematter.network.ChunkMapPayload;
import dev.latrox.rematter.network.ClientChemistry;
import dev.latrox.rematter.network.ClientChunkMaps;
import dev.latrox.rematter.network.MachineActionPayload;
import dev.latrox.rematter.network.StockFavoriteTogglePayload;
import dev.latrox.rematter.network.StockQueryPayload;
import dev.latrox.rematter.network.StructureHintPayload;
import dev.latrox.rematter.network.TerminalCanisterActionPayload;
import dev.latrox.rematter.network.TerminalDeviceActionPayload;
import dev.latrox.rematter.network.TerminalDevicesPayload;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import org.anti_ad.mc.ipn.api.IPNIgnore;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.lwjgl.glfw.GLFW;

/** Compact machine controls, a real storage list and embedded terminal devices; all writes stay server-authoritative. */
@IPNIgnore
@IPNPlayerSideOnly
public final class MachineScreen extends AbstractContainerScreen<MachineMenu> implements SubstanceHoverProvider {
    private static final int W=216,H=216;
    private final ScrollModel stockScroll=new ScrollModel(3),deviceScroll=new ScrollModel(5);
    private final ScrollBar stockBar=new ScrollBar(stockScroll),deviceBar=new ScrollBar(deviceScroll);
    private final List<StockRow> stockRows=new ArrayList<>();
    private final List<DeviceRow> deviceRows=new ArrayList<>();
    private final List<DarkButton> filters=new ArrayList<>();
    private final Set<String> phaseFilter=new HashSet<>();
    private EditBox search;
    private MachineBatchField batchAmount;
    private DarkButton labGoalTab;
    private DarkButton machineTab,devicesTab,monitorTab,researchTab,upgradesTab,anchorTab,settingsTab,returnBtn,canisterDrain,terminalRequest,reservesBtn,stockRulesBtn,atlasBtn,netConsolidateBtn,consolidateCells,choose,primary,repeat,pause,cancel,buildHint,leachingBtn;
    private MachineSettingsPanel settingsPanel;
    private ResearchPanel researchPanel;
    private PrimalConverterPanel converterPanel;
    private EnergyMatrixPanel matrixPanel;
    private EnergyReactorPanel reactorPanel;
    private TerminalMonitorPanel monitorPanel;
    private boolean favoritesOnly,observing,observingMonitor;
    private String deviceSearch="";
    private List<MachineSnapshot.Entry> shownEntries=List.of();
    private List<TerminalDevicesPayload.Device> shownDevices=List.of();
    private StockQuery sentQuery;
    private int shownFavorites=-1;
    private MachineMenu.Stock shownStock;
    private ChemistryRegistry shownCatalogue;
    private StockFilter shownFilter;
    private net.minecraft.locale.Language shownLanguage;
    private int layoutWidth=-1,layoutHeight=-1;
    private final MachineReadout readout;
    private MachineBlueprintPanel blueprintPanel;
    private MachineUpgradesPanel upgradesPanel;

    public MachineScreen(MachineMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, W, H);
        readout = new MachineReadout(menu);
    }

    private boolean main(){return menu.view()==MachineMenu.View.MAIN;}
    private boolean configuration(){return menu.view()==MachineMenu.View.CONFIGURATION;}
    private boolean machines(){return menu.view()==MachineMenu.View.MACHINES&&menu.kind()==MachineKind.TERMINAL;}
    private boolean monitoring(){return menu.view()==MachineMenu.View.MONITOR&&menu.kind()==MachineKind.TERMINAL;}
    private boolean passive(){return !menu.kind().processes()&&!menu.kind().generator()&&!menu.kind().isEnergyMatrix()&&!menu.kind().isEnergyReactor();}
    private boolean matrix(){return menu.kind().isEnergyMatrix();}
    private boolean reactor(){return menu.kind().isEnergyReactor();}
    private boolean researching(){return menu.view()==MachineMenu.View.RESEARCH&&menu.kind()==MachineKind.ANALYZER;}
    private boolean upgrades(){return menu.view()==MachineMenu.View.UPGRADES&&menu.supportsUpgradesTab();}
    private boolean anchor(){return menu.view()==MachineMenu.View.ANCHOR&&menu.supportsAnchorTab();}
    private boolean converter(){return menu.kind()==MachineKind.PRIMAL_CONVERTER;}
    private boolean hasRightRailSlots(){return menu.kind()==MachineKind.ANALYZER||menu.kind()==MachineKind.TRANSMUTATION_REACTOR||menu.kind()==MachineKind.PRIMAL_REACTOR||menu.kind().isEnergyReactor();}
    private boolean disk(){return menu.diskRole();}
    private boolean terminal(){return menu.kind()==MachineKind.TERMINAL;}
    private boolean handPreparator(){return menu.kind()==MachineKind.HAND_PREPARATOR;}
    private boolean industrial(){return IndustrialStructure.isIndustrial(menu.kind());}
    private boolean selecting(){return menu.kind().selectable();}
    private int accent(){return machineAccent(menu.kind());}
    private static boolean working(String s){return List.of("working","grinding","sieving","collecting","dosing","mixing","packing","pressing","sintering","cooling").contains(s);}
    private boolean driveRecovery(){return disk()&&java.util.stream.IntStream.of(1,2,3,4,10,11,12,13,14).anyMatch(i->menu.slots.get(i).hasItem());}
    private boolean storageList(){return main()&&passive();}
    private int stockX(){return disk()?82:8;}
    private int stockY(){return terminal()?50:disk()?42:48;}
    private int stockWidth(){return 180-stockX();}
    private int stockCount(){return terminal()?8:3;}
    private UUID player(){return minecraft.player==null?null:minecraft.player.getUUID();}
    private boolean favorite(MachineSnapshot.StockKey key){return player()!=null&&StockFavorites.get().contains(player(),key);}
    private void toggleFavorite(MachineSnapshot.Entry entry){
        if(player()!=null){
            StockFavorites.get().toggle(player(),entry.key());
            ClientPacketDistributor.sendToServer(new StockFavoriteTogglePayload(entry.key()));
            shownFilter=null;
            refresh();
        }
    }
    private boolean hasDrainableCanister(){
        if(minecraft.player==null)return false;
        var inv=minecraft.player.getInventory();
        for(int i=0;i<inv.getContainerSize();i++){
            var st=inv.getItem(i);
            if(st.getItem() instanceof PressurizedCanisterItem&&st.getCount()==1
                    &&PressurizedCanisterData.read(st) instanceof PressurizedCanisterData.State.Matter){
                return true;
            }
        }
        return false;
    }

    @Override protected void init(){
        layoutWidth=width;layoutHeight=height;
        super.init();leftPos=Math.max(23,leftPos);
        labGoalTab = addRenderableWidget(DarkButton.icon(UiIcon.TARGET, Component.translatable("screen.rematter.lab.title"), Component.translatable("screen.rematter.lab.open"),
                leftPos-22, topPos+66, 24, 22, button -> {
                    var goal = PinnedLabGoal.current();
                    if (goal != null) minecraft.pushGuiLayer(new LabGoalScreen(goal, menu));
                }));
        labGoalTab.setAccent(accent());
        String query=search==null?"":search.getValue();
        machineTab=tab(UiIcon.MACHINE,ui("tab_machine"),0,MachineMenu.View.MAIN);
        devicesTab=tab(UiIcon.DEVICES,ui("tab_machines"),1,MachineMenu.View.MACHINES);
        monitorTab=tab(UiIcon.MONITOR,ui("tab_monitor"),2,MachineMenu.View.MONITOR);
        researchTab=tab(UiIcon.RESEARCH,ui("tab_research"),1,MachineMenu.View.RESEARCH);
        upgradesTab=tab(UiIcon.SLOT_UPGRADE,ui("tab_upgrades"),1,MachineMenu.View.UPGRADES);
        anchorTab=tab(UiIcon.LOCATE,ui("tab_anchor"),2,MachineMenu.View.ANCHOR);
        settingsTab=tab(UiIcon.SETTINGS,ui("tab_settings"),3,MachineMenu.View.CONFIGURATION);
        search=addRenderableWidget(new EditBox(font,leftPos+27,topPos+24,82,12,tr("search")));
        search.setBordered(false);search.setTextColor(TEXT);search.setMaxLength(128);search.setValue(query);
        search.setResponder(value->{stockScroll.setOffset(0);deviceScroll.setOffset(0);shownFilter=null;refresh();});
        filters.clear();
        for(int i=0;i<4;i++){
            int index=i;var icon=new UiIcon[]{UiIcon.STAR,UiIcon.SOLID,UiIcon.LIQUID,UiIcon.GAS}[i];
            var label=tr("filter_"+new String[]{"favorites","solid","liquid","gas"}[i]);
            var b=addRenderableWidget(DarkButton.icon(icon,label,tr("filter_"+new String[]{"favorites","solid","liquid","gas"}[i]+"_hint"),leftPos+116+i*18,topPos+20,16,16,button->{
                if(index==0)favoritesOnly=!favoritesOnly;
                else{String phase=new String[]{"","solid","liquid","gas"}[index];if(!phaseFilter.remove(phase))phaseFilter.add(phase);}
                stockScroll.setOffset(0);shownFilter=null;refresh();
            }));b.setAccent(accent());filters.add(b);
        }
        canisterDrain=addRenderableWidget(DarkButton.icon(UiIcon.LOAD,tr("terminal.drain_canister"),tr("terminal.drain_canister_hint"),leftPos+190,topPos+20,18,16,
                b->ClientPacketDistributor.sendToServer(new TerminalCanisterActionPayload(menu.containerId,"","",true))));
        terminalRequest=addRenderableWidget(DarkButton.icon(UiIcon.QUEUE_ADD,tr("terminal.request.open"),tr("terminal.request.open_hint"),leftPos+190,topPos+38,18,16,
                b->minecraft.pushGuiLayer(new TerminalRequestScreen(menu))));
        reservesBtn=addRenderableWidget(DarkButton.icon(UiIcon.LOCKED,tr("terminal.reserves"),tr("terminal.reserves_hint"),leftPos+190,topPos+56,18,16,
                b->minecraft.pushGuiLayer(new NetworkReservesScreen(menu))));
        stockRulesBtn=addRenderableWidget(DarkButton.icon(UiIcon.LOOP,tr("terminal.stock_rules"),tr("terminal.stock_rules_hint"),leftPos+190,topPos+74,18,16,
                b->minecraft.pushGuiLayer(new NetworkStockRulesScreen(menu))));
        atlasBtn=addRenderableWidget(DarkButton.icon(UiIcon.MATTER,tr("atlas.title"),tr("atlas.open_hint"),leftPos+190,topPos+92,18,16,
                b->minecraft.pushGuiLayer(new MatterAtlasScreen(menu,accent()))));
        netConsolidateBtn=addRenderableWidget(DarkButton.icon(UiIcon.EXCHANGE,tr("terminal.consolidate"),tr("terminal.consolidate_hint"),leftPos+190,topPos+110,18,16,
                b->send(MachineMenu.CONSOLIDATE_NETWORK_CELLS)));
        consolidateCells=addRenderableWidget(DarkButton.icon(UiIcon.EXCHANGE,tr("drive.consolidate"),tr("drive.consolidate_hint"),leftPos+190,topPos+20,18,16,
                b->send(MachineMenu.CONSOLIDATE_DRIVE_CELLS)));
        choose=addRenderableWidget(DarkButton.labelIcon(UiIcon.RECIPE,ui("recipe"),tr("choose_hint"),leftPos+24,topPos+19,162,16,b->{if(menu.kind()==MachineKind.INDUSTRIAL_PREPARATOR)action(MachineActionPayload.Action.ASSAY,"",0);else if(selecting())minecraft.pushGuiLayer(new ProcessSelectionScreen(menu));}));
        batchAmount=addRenderableWidget(new MachineBatchField(font,leftPos+24,topPos+101));
        batchAmount.setResponder(value->{if(batchAmount.visible)refresh();});
        primary=button(tr("start"),tr("start_once_hint"),24,101,58,b->pressPrimary());
        repeat=addRenderableWidget(DarkButton.icon(UiIcon.LOOP_OFF,ui("repeat_off"),tr("continuous_hint"),leftPos+86,topPos+101,18,18,b->send(5)));
        pause=addRenderableWidget(DarkButton.icon(UiIcon.PAUSE,tr("pause"),tr("pause_hint"),leftPos+108,topPos+101,18,18,b->send(2)));
        cancel=addRenderableWidget(DarkButton.icon(UiIcon.CANCEL,tr("cancel_job"),tr("cancel_job_hint"),leftPos+130,topPos+101,18,18,b->send(MachineMenu.CANCEL_JOB)));
        buildHint=button(ui("missing_part"),tr("locate_part_hint"),24,101,138,b->{if(menu.structurePreviewEnabled())ClientStructureHints.clear();send(MachineMenu.TOGGLE_STRUCTURE_PREVIEW);});
        leachingBtn=addRenderableWidget(DarkButton.labelIcon(UiIcon.SLOT_UPGRADE,tr("leaching_mode.off"),tr("leaching_mode_hint"),leftPos+108,topPos+101,100,18,b->cycleLeachingMode()));
        returnBtn=addRenderableWidget(DarkButton.icon(UiIcon.BACK,tr("terminal.return"),tr("terminal.return_hint"),leftPos+W-24,topPos+1,16,16,b->send(MachineMenu.RETURN_TO_TERMINAL)));
        stockRows.clear();for(int i=0;i<8;i++){var row=new StockRow();stockRows.add(addRenderableWidget(row));}
        deviceRows.clear();for(int i=0;i<5;i++){var row=new DeviceRow();deviceRows.add(row);addRenderableWidget(row.open);addRenderableWidget(row.queue);addRenderableWidget(row.cancel);}
        settingsPanel=new MachineSettingsPanel(menu,minecraft,font,w->addRenderableWidget(w),this::rebuildWidgets,leftPos+8,topPos+20,200);
        blueprintPanel = new MachineBlueprintPanel(readout, settingsPanel, font);
        upgradesPanel = new MachineUpgradesPanel(readout, font);
        settingsPanel.initWidgets();
        researchPanel=new ResearchPanel(menu,minecraft,font,w->addRenderableWidget(w),leftPos+8,topPos+20,200,188);researchPanel.initWidgets();
        converterPanel=new PrimalConverterPanel(menu,minecraft,font,w->addRenderableWidget(w),leftPos+8,topPos+20,200,100);converterPanel.initWidgets();
        matrixPanel=new EnergyMatrixPanel(menu,font,w->addRenderableWidget(w),leftPos+8,topPos+20,200);matrixPanel.initWidgets();
        reactorPanel=new EnergyReactorPanel(menu,font,w->addRenderableWidget(w),()->send(2),leftPos+8,topPos+20,200);reactorPanel.initWidgets();
        monitorPanel=new TerminalMonitorPanel(menu,font,w->addRenderableWidget(w),leftPos+8,topPos+20,200);monitorPanel.initWidgets();
        if(menu.structureHint().containerId()==menu.containerId)ClientStructureHints.accept(menu.structureHint());
        refresh();
    }
    @Override protected void setInitialFocus(){}
    /** Native recipe viewers return this same screen; retain its exact focus, filters and scroll at the same size. */
    @Override protected void repositionElements(){if(layoutWidth!=width||layoutHeight!=height)super.repositionElements();}
    private DarkButton button(Component name,Component hint,int x,int y,int width,Button.OnPress action){return addRenderableWidget(DarkButton.labelIcon(UiIcon.START,name,hint,leftPos+x,topPos+y,width,18,action));}
    private DarkButton tab(UiIcon icon,Component name,int row,MachineMenu.View view){return addRenderableWidget(DarkButton.icon(icon,name,ui(switch(view){case MAIN->"tab_machine_hint";case MACHINES->"tab_machines_hint";case MONITOR->"tab_monitor_hint";case RESEARCH->"tab_research_hint";case UPGRADES->"tab_upgrades_hint";case ANCHOR->"tab_anchor_hint";case CONFIGURATION->"tab_settings_hint";}),leftPos-22,topPos+18+row*24,24,22,b->setView(view)));}
    public void setView(MachineMenu.View view){
        if(observing&&view!=MachineMenu.View.MACHINES){send(MachineMenu.CLOSE_TERMINAL_DEVICES);observing=false;}
        if(observingMonitor&&view!=MachineMenu.View.MONITOR){send(MachineMenu.CLOSE_TERMINAL_MONITOR);observingMonitor=false;}
        if(view==MachineMenu.View.MACHINES&&!observing&&terminal()) {menu.resetTerminalDevices();send(MachineMenu.OPEN_TERMINAL_DEVICES);observing=true;}
        if(view==MachineMenu.View.MONITOR&&!observingMonitor&&terminal()) {menu.resetTerminalMonitor();send(MachineMenu.OPEN_TERMINAL_MONITOR);observingMonitor=true;}
        menu.setView(view);
        if(menu.view()==MachineMenu.View.ANCHOR)ClientPacketDistributor.sendToServer(new ChunkMapPayload.Request(menu.containerId));
        TextInputFocus.blurAny(this);
        search.setValue("");stockScroll.setOffset(0);deviceScroll.setOffset(0);refresh();
    }
    public List<Rect2i> viewerExclusionAreas(){var result=new ArrayList<Rect2i>();for(var tab:List.of(machineTab,devicesTab,monitorTab,researchTab,upgradesTab,anchorTab,settingsTab,labGoalTab))if(tab!=null&&tab.visible)result.add(new Rect2i(tab.getX(),tab.getY(),tab.getWidth(),tab.getHeight()));return result;}
    @Override protected boolean hasClickedOutside(double mx,double my,int x,int y){for(var r:viewerExclusionAreas())if(mx>=r.getX()&&mx<r.getX()+r.getWidth()&&my>=r.getY()&&my<r.getY()+r.getHeight())return false;return super.hasClickedOutside(mx,my,x,y);}
    private static Component lines(List<Component> values){var text=Component.empty();for(var value:values){if(!text.getSiblings().isEmpty())text.append("\n");text.append(value);}return text;}
    private boolean validSelection(){var s=menu.snapshot();return s.selected()>=0&&!s.preview().id().isEmpty()&&s.selectedId().equals(s.preview().id())&&!s.status().equals("selection_unavailable");}
    private void pressPrimary() {
        if (menu.kind().generator()) { send(2); return; }
        var decision = MachinePrimaryAction.forSnapshot(menu.snapshot());
        if (decision.opensRecipeSelection()) minecraft.pushGuiLayer(new ProcessSelectionScreen(menu));
        else if (selecting() && !menu.snapshot().networkControlled() && validSelection()) submitBatches();
        else if (decision.enabled() && decision.menuAction() >= 0) send(decision.menuAction());
    }
    private void submitBatches() {
        var snapshot = menu.snapshot();
        int count = batchAmount.request(snapshot);
        if (!main() || !primary.visible || !primary.active || !validSelection() || count == 0) return;
        action(MachineActionPayload.Action.QUEUE_BATCHES, snapshot.selectedId(), count);
        batchAmount.reset(this);
    }
    private void send(int action){if(minecraft.gameMode!=null)minecraft.gameMode.handleInventoryButtonClick(menu.containerId,action);}
    private void deviceAction(TerminalDevicesPayload.Device device,TerminalDeviceActionPayload.Action action){if(device!=null)ClientPacketDistributor.sendToServer(new TerminalDeviceActionPayload(menu.containerId,device.location(),action,action==TerminalDeviceActionPayload.Action.QUEUE_BATCH?device.recipeId():""));}
    private List<MachineSnapshot.Entry> entries(){
        var stock=menu.stock();var catalogue=ClientChemistry.current();var language=net.minecraft.locale.Language.getInstance();
        var filter=new StockFilter(search.getValue(),phaseFilter,favoritesOnly);int revision=StockFavorites.get().revision();
        if(stock==shownStock&&catalogue==shownCatalogue&&filter.equals(shownFilter)&&revision==shownFavorites&&language==shownLanguage)return shownEntries;
        var query=filter.query(player()==null?Set.of():StockFavorites.get().of(player()),catalogue.substances(),d->SubstanceNames.name(d).getString(),SubstanceLabels::iconLabel);
        if(!query.equals(sentQuery)){sentQuery=query;ClientPacketDistributor.sendToServer(new StockQueryPayload(menu.containerId,query));}
        shownEntries=filter.apply(stock.entries(),this::favorite,e->name(e).getString(),SubstanceLabels::iconLabel);
        shownStock=stock;shownCatalogue=catalogue;shownFilter=filter;shownFavorites=revision;shownLanguage=language;return shownEntries;
    }
    private void refresh(){
        if(search==null)return;var s=menu.snapshot();boolean ready=s.containerId()==menu.containerId;
        for(var control:List.of(machineTab,devicesTab,monitorTab,researchTab,upgradesTab,anchorTab,settingsTab,returnBtn,canisterDrain,terminalRequest,reservesBtn,stockRulesBtn,netConsolidateBtn,consolidateCells,choose,primary,repeat,pause,cancel,buildHint,leachingBtn))control.setAccent(machineAccent(menu.kind()));

        var labGoal = PinnedLabGoal.current();
        labGoalTab.visible = ready && labGoal != null && (menu.kind() == MachineKind.DRIVE || menu.kind() == MachineKind.REACTOR);
        if (labGoalTab.visible) {
            labGoalTab.setMessage(Component.translatable("screen.rematter.lab.title"));
            labGoalTab.setTooltip(Tooltip.create(Component.translatable("screen.rematter.lab.title").copy().append("\n").append(labGoal.title()).append("\n").append(Component.translatable("screen.rematter.lab.open"))));
        }
        boolean singleStructurePage=ready&&menu.unformedIndustrial();
        if(singleStructurePage){
            if(observing){send(MachineMenu.CLOSE_TERMINAL_DEVICES);observing=false;}
            if(observingMonitor){send(MachineMenu.CLOSE_TERMINAL_MONITOR);observingMonitor=false;}
            menu.setView(MachineMenu.View.CONFIGURATION);
        }
        if(menu.wireless()&&configuration())menu.setView(MachineMenu.View.MAIN);
        machineTab.setMessage(ui(terminal()?"tab_storage":passive()?"tab_contents":"tab_machine"));
        machineTab.setIcon(passive()?UiIcon.STOCK:UiIcon.MACHINE);
        machineTab.setTooltip(Tooltip.create(machineTab.getMessage().copy().append("\n").append(ui(terminal()?"tab_storage_hint":passive()?"tab_contents_hint":"tab_machine_hint"))));
        machineTab.setSelected(main());devicesTab.setSelected(machines());monitorTab.setSelected(monitoring());upgradesTab.setSelected(upgrades());anchorTab.setSelected(anchor());settingsTab.setSelected(configuration());
        machineTab.visible=!singleStructurePage;
        devicesTab.visible=!singleStructurePage&&terminal();
        monitorTab.visible=!singleStructurePage&&terminal();
        researchTab.visible=!singleStructurePage&&menu.kind()==MachineKind.ANALYZER;researchTab.setSelected(researching());
        upgradesTab.visible=!singleStructurePage&&menu.supportsUpgradesTab();
        if(upgradesTab.visible){
            upgradesTab.setTooltip(Tooltip.create(lines(List.of(ui("tab_upgrades"),ui("tab_upgrades_hint"),readout.upgradeSummaryLine()))));
        }
        anchorTab.visible=!singleStructurePage&&!menu.wireless()&&menu.supportsAnchorTab();
        settingsTab.visible=!singleStructurePage&&!menu.wireless();
        int tabRow=0;
        for(var tabButton:List.of(machineTab,devicesTab,monitorTab,researchTab,upgradesTab,anchorTab,settingsTab,labGoalTab)){
            if(tabButton.visible)tabButton.setY(topPos+18+tabRow++*24);
        }
        returnBtn.visible=returnBtn.active=ready&&menu.remote();
        boolean list=ready&&(storageList()||machines());search.visible=search.active=list;
        search.setWidth(machines()?154:82);search.setHint(tr("ui.search_short").copy().withStyle(style->style.withColor(MUTED&0xffffff)));search.setSuggestion(null);if(!list)TextInputFocus.blur(this,search);
        for(int i=0;i<filters.size();i++){var b=filters.get(i);b.visible=b.active=ready&&storageList();b.setSelected(i==0?favoritesOnly:phaseFilter.contains(new String[]{"","solid","liquid","gas"}[i]));}
        canisterDrain.visible=ready&&terminal()&&main();canisterDrain.active=canisterDrain.visible&&hasDrainableCanister();
        terminalRequest.visible=ready&&terminal()&&main();terminalRequest.active=terminalRequest.visible&&s.network().status().equals("ready");
        reservesBtn.visible=ready&&terminal()&&main();reservesBtn.active=reservesBtn.visible&&s.network().status().equals("ready");
        stockRulesBtn.visible=ready&&terminal()&&main();stockRulesBtn.active=stockRulesBtn.visible&&s.network().status().equals("ready");
        atlasBtn.visible=ready&&terminal()&&main();atlasBtn.active=atlasBtn.visible;
        netConsolidateBtn.visible=ready&&terminal()&&main();netConsolidateBtn.active=netConsolidateBtn.visible&&s.network().status().equals("ready");
        consolidateCells.visible=ready&&menu.kind()==MachineKind.DRIVE&&main();
        consolidateCells.active=consolidateCells.visible&&s.status().equals("ready")&&s.cells().stream().filter(c->c.readable()&&c.capacity()>0).count()>=2;
        settingsPanel.setVisible(ready&&configuration()&&!driveRecovery());if(configuration()&&!driveRecovery())settingsPanel.tick();
        researchPanel.setVisible(ready&&researching());if(researching())researchPanel.tick();
        converterPanel.setVisible(ready&&main()&&converter());if(main()&&converter())converterPanel.tick();
        matrixPanel.setVisible(ready&&main()&&matrix());if(main()&&matrix())matrixPanel.tick();
        reactorPanel.setVisible(ready&&main()&&reactor());if(main()&&reactor())reactorPanel.tick();
        monitorPanel.setVisible(ready&&monitoring());if(monitoring())monitorPanel.tick();
        var decision=MachinePrimaryAction.forSnapshot(s);boolean process=ready&&main()&&!passive()&&!matrix()&&!reactor();
        choose.visible=process&&!converter()&&!menu.kind().generator();choose.active=process&&!s.networkControlled()&&(selecting()&&s.choiceCount()>0||menu.kind()==MachineKind.INDUSTRIAL_PREPARATOR);
        choose.setWidth(hasRightRailSlots()?162:184);
        choose.setIcon(menu.kind()==MachineKind.INDUSTRIAL_PREPARATOR&&readout.extraFlag("assay")?UiIcon.ANALYSE:UiIcon.RECIPE);
        choose.setMessage(readout.previewTitle(s));choose.setTooltip(Tooltip.create(lines(readout.recipeDetails(s))));
        if(menu.kind()==MachineKind.INDUSTRIAL_PREPARATOR)choose.setMessage(ui(readout.extraFlag("assay")?"assay":"preparation"));
        primary.visible=process&&!converter()&&decision.visible();primary.active=decision.enabled();primary.setMessage(tr(decision.labelKey()));
        primary.setIcon(switch(decision.action()) {
            case CHOOSE_RECIPE -> UiIcon.RECIPE; case MAKE_ONCE -> UiIcon.MAKE_ONE;
            case START -> menu.kind()==MachineKind.ANALYZER?UiIcon.ANALYSE:UiIcon.START;
            case PAUSE -> UiIcon.PAUSE; case RESUME -> UiIcon.RESUME;
            case CRANK -> UiIcon.CRANK; case LOCAL_CONTROL -> UiIcon.MANUAL; case NONE -> UiIcon.START;
        });
        if(decision.opensRecipeSelection())primary.setMessage(ui("choose"));
        if(decision.visible())primary.setTooltip(Tooltip.create(tr(decision.labelKey()).copy().append("\n").append(tr(decision.hintKey()))));
        boolean selectable=process&&selecting()&&!s.networkControlled();
        boolean valid=s.selected()>=0&&!s.preview().id().isEmpty()&&s.selectedId().equals(s.preview().id())&&!s.status().equals("selection_unavailable");
        repeat.visible=selectable;repeat.active=valid;repeat.setMessage(ui("loop"));repeat.setIcon(s.repeat()?UiIcon.LOOP:UiIcon.LOOP_OFF);repeat.setTooltip(Tooltip.create(ui(s.repeat()?"repeat_on":"repeat_off").copy().append("\n").append(tr("continuous_hint"))));repeat.setSelected(s.repeat());
        pause.visible=selectable&&(s.repeat()||s.queuedBatches()>0);pause.active=pause.visible;
        pause.setMessage(tr(s.running()?"pause":"resume"));pause.setIcon(s.running()?UiIcon.PAUSE:UiIcon.RESUME);pause.setTooltip(Tooltip.create(pause.getMessage().copy().append("\n").append(tr("pause_hint"))));pause.setSelected(!s.running());
        boolean cancelSelectable=selectable&&(s.repeat()||s.queuedBatches()>0||menu.progress().progress()>0);
        boolean cancelDirect=process&&!selecting()&&!handPreparator()&&!converter()&&!menu.kind().generator()&&!s.networkControlled()
                &&menu.progress().progress()>0&&!(menu.kind()==MachineKind.ANALYZER&&readout.extraFlag("researchRunning"));
        cancel.visible=cancel.active=cancelSelectable||cancelDirect;
        boolean showAmount=selectable&&valid&&!s.repeat()&&!(industrial()&&!s.structure().formed());
        // Keep all four actions inside the 162 px row beside the upgrade slots.
        int gap=showAmount?2:4;
        int primaryWidth=showAmount?60:58;
        primary.setX(leftPos+24+(showAmount?MachineBatchField.WIDTH+gap:0));
        repeat.setX(primary.getX()+primaryWidth+gap);
        pause.setX(repeat.getX()+repeat.getWidth()+gap);
        cancel.setX(cancelSelectable?pause.getX()+pause.getWidth()+gap:leftPos+86);
        batchAmount.update(this,s,primary,showAmount);
        if(selectable&&valid&&!showAmount)primary.active=false;
        if(menu.kind().generator()){primary.visible=main();primary.active=main();primary.setMessage(tr(s.running()?"pause":"start"));primary.setIcon(s.running()?UiIcon.PAUSE:UiIcon.START);primary.setTooltip(Tooltip.create(primary.getMessage().copy().append("\n").append(tr("pause_hint"))));}
        if(s.status().equals("requires_research")||s.status().equals("requires_field")||s.status().equals("requires_catalyst")||s.status().equals("requires_seed"))primary.active=repeat.active=false;
        int fullW=hasRightRailSlots()?162:184;
        primary.setWidth(s.networkControlled()||handPreparator()||menu.kind().generator()?fullW:primaryWidth);
        buildHint.setWidth(fullW);
        buildHint.visible=process&&industrial()&&!s.structure().formed()&&menu.structureHint().present();
        buildHint.active=buildHint.visible;
        if(buildHint.visible){
            boolean previewOn=menu.structurePreviewEnabled();
            int hintCount=Math.max(1,menu.structureHint().entries().size());
            buildHint.setIcon(previewOn?UiIcon.LOCATE:UiIcon.CANCEL);
            buildHint.setSelected(previewOn);
            buildHint.setMessage(tr("missing_parts_toggle",hintCount,tr(previewOn?"on":"off")));
            buildHint.setTooltip(Tooltip.create(lines(structureHintDetails(menu.structureHint(),previewOn))));
            primary.visible=repeat.visible=pause.visible=cancel.visible=false;
        }
        boolean showLeaching=process&&menu.kind()==MachineKind.INDUSTRIAL_DECOMPOSER&&!s.networkControlled()&&!buildHint.visible;
        leachingBtn.visible=leachingBtn.active=showLeaching;
        if(showLeaching){
            int lx=cancel.visible?108:86;
            leachingBtn.setX(leftPos+lx);
            leachingBtn.setWidth(208-lx);
            var mode=OreProcessing.LeachingMode.load(readout.extraString("leachingMode")).clamp(industrial());
            leachingBtn.setIcon(mode==OreProcessing.LeachingMode.OFF?UiIcon.SLOT_UPGRADE:UiIcon.GAS);
            leachingBtn.setMessage(Component.translatable("screen.rematter.leaching_mode."+mode.id()));
            leachingBtn.setSelected(mode!=OreProcessing.LeachingMode.OFF);
            var tip=new ArrayList<Component>();
            tip.add(tr("leaching_mode_detail",Component.translatable("screen.rematter.leaching_mode."+mode.id())));
            String tierId=readout.extraString("activeOreTier");
            if(!tierId.isEmpty())tip.add(tr("leaching_mode_active",tr("leaching_tier."+tierId)));
            else if(readout.extraFlag("enrichmentInstalled"))tip.add(ui("upgrade_enrichment_active"));
            tip.add(tr("leaching_mode_hint"));
            tip.add(tr("leaching_mode_tiers"));
            leachingBtn.setTooltip(Tooltip.create(lines(tip)));
        }
        for(var row:stockRows)row.visible=row.active=false;
        stockScroll.setVisibleRows(stockCount());
        if(ready&&storageList()){
            var values=entries();stockScroll.setSize(values.size());
            for(int i=0;i<stockCount();i++){var row=stockRows.get(i);int index=stockScroll.offset()+i;row.show(index<values.size()?values.get(index):null);row.setX(leftPos+stockX());row.setY(topPos+stockY()+18*i);row.setWidth(stockWidth());row.visible=row.active=row.entry!=null;}
            stockBar.setBounds(leftPos+183,topPos+stockY(),5,stockCount()*18);
        }
        if(ready&&machines()){
            String query=search.getValue().strip().toLowerCase(Locale.ROOT);
            shownDevices=menu.terminalDevices().devices().stream().filter(d->{
                String dimTag=CustomNames.shortDimensionLabel(d.dimensionId());
                String haystack=(d.customName()+" "+Component.translatable("block.rematter."+d.kind().id()).getString()+" "+SubstanceNames.choice(d.kind(),d.recipeId()).getString()+" "+dimTag+" "+d.dimensionId()+" "+d.position().toShortString()).toLowerCase(Locale.ROOT);
                return haystack.contains(query);
            }).toList();
            deviceScroll.setSize(shownDevices.size());deviceBar.setBounds(leftPos+183,topPos+42,5,150);
        }
        for(int i=0;i<deviceRows.size();i++){var row=deviceRows.get(i);int index=deviceScroll.offset()+i;row.show(ready&&machines()&&index<shownDevices.size()?shownDevices.get(index):null,topPos+42+i*30);}
    }
    @Override protected void containerTick(){super.containerTick();refresh();}
    @Override public void onClose(){if(observing)send(MachineMenu.CLOSE_TERMINAL_DEVICES);if(observingMonitor)send(MachineMenu.CLOSE_TERMINAL_MONITOR);super.onClose();}
    @Override public boolean keyPressed(KeyEvent event){
        if(batchAmount.handleKey(this,event,this::submitBatches))return true;
        if(researching()&&researchPanel.handlesKey(event))return true;
        if(main()&&converter()&&converterPanel.handlesKey(event))return true;
        if(configuration()&&settingsPanel.handlesKey(event))return true;
        if(search!=null&&search.visible&&search.isFocused()&&event.key()!=GLFW.GLFW_KEY_ESCAPE&&event.key()!=GLFW.GLFW_KEY_TAB){
            var model=machines()?deviceScroll:stockScroll;
            if(event.key()==GLFW.GLFW_KEY_UP||event.key()==GLFW.GLFW_KEY_DOWN||event.key()==GLFW.GLFW_KEY_PAGE_UP||event.key()==GLFW.GLFW_KEY_PAGE_DOWN){model.key(event.key());refresh();return true;}
            search.keyPressed(event);return true;
        }
        return super.keyPressed(event);
    }
    @Override public boolean charTyped(CharacterEvent event){
        if(main()&&converter()&&converterPanel.handlesChar(event))return true;
        if(configuration()&&settingsPanel.handlesChar(event))return true;
        return super.charTyped(event);
    }
    @Override public boolean mouseScrolled(double x,double y,double sx,double sy){if(monitoring()&&monitorPanel.mouseScrolled(x,y,sy))return true;if(researching()&&researchPanel.mouseScrolled(x,y,sx,sy))return true;if(main()&&converter()&&converterPanel.mouseScrolled(x,y,sx,sy))return true;if((storageList()||machines())&&inside(x-leftPos,y-topPos,8,40,180,terminal()?154:72)){(machines()?deviceScroll:stockScroll).wheel(sy);refresh();return true;}return super.mouseScrolled(x,y,sx,sy);}
    @Override public boolean mouseClicked(MouseButtonEvent event,boolean doubleClick){
        if(search!=null&&search.visible&&TextInputFocus.clickSearchInset(this,search,event,leftPos+8,topPos+20,machines()?180:104,18))return true;
        if(configuration()&&!driveRecovery()&&settingsPanel.handlesClick(this,event))return true;
        if(batchAmount.click(this,event))return true;
        if(main()&&converter()&&converterPanel.handlesClick(this,event))return true;
        TextInputFocus.beforeMouseClick(this,event);
        if(event.button()==1){var hovered=substanceAt(event.x(),event.y());if(hovered.isPresent()){SubstanceDetails.open(hovered.get(),accent());return true;}}if(monitoring()&&monitorPanel.mouseClicked(event))return true;if(researching()&&researchPanel.mouseClicked(event,doubleClick))return true;var bar=machines()?deviceBar:stockBar;if((machines()||storageList())&&bar.mouseClicked(event.x(),event.y(),event.button())){refresh();return true;}return super.mouseClicked(event,doubleClick);}
    @Override public boolean mouseDragged(MouseButtonEvent event,double dx,double dy){if(monitoring()&&monitorPanel.mouseDragged(event))return true;if(researching()&&researchPanel.mouseDragged(event,dx,dy))return true;var bar=machines()?deviceBar:stockBar;if((machines()||storageList())&&bar.mouseDragged(event.x(),event.y())){refresh();return true;}return super.mouseDragged(event,dx,dy);}
    @Override public boolean mouseReleased(MouseButtonEvent event){if(monitoring()&&monitorPanel.mouseReleased())return true;if(researching()&&researchPanel.mouseReleased(event))return true;if(stockBar.mouseReleased()||deviceBar.mouseReleased())return true;return super.mouseReleased(event);}

    @Override public void extractBackground(GuiGraphicsExtractor g,int mx,int my,float partial){
        super.extractBackground(g,mx,my,partial);
        ScreenChrome.panel(g,leftPos,topPos,W,H);
        g.fill(leftPos+8,topPos+17,leftPos+208,topPos+18,BORDER);g.fill(leftPos+8,topPos+17,leftPos+56,topPos+18,machineAccent(menu.kind()));
        batchAmount.background(g);
        if(main()&&converter())converterPanel.extractBackground(g);
        if(configuration()&&!driveRecovery())settingsPanel.extractBackground(g);
        if(monitoring())monitorPanel.drawBackground(g);
        if(search!=null&&search.visible)ScreenChrome.inset(g,leftPos+8,topPos+20,machines()?180:104,18);
        if(machines())for(var row:deviceRows)if(row.device!=null)ScreenChrome.inset(g,leftPos+8,row.y,174,28);
        if(main()&&!passive()&&!converter()&&!matrix()&&!reactor()){
            if(handPreparator())ScreenChrome.icon(g,UiIcon.CRANK,leftPos+6,topPos+40,MUTED);
            else{
                ScreenChrome.inset(g,leftPos+8,topPos+19,12,56);
                int cap=Math.max(1,menu.progress().energyCapacity());
                int fill=(int)Math.clamp(52L*menu.progress().energy()/cap,0,52);
                g.fill(leftPos+10,topPos+73-fill,leftPos+18,topPos+73,menu.progress().energy()==0?WARNING:accent());
            }
            if(!menu.kind().generator())arrow(g,leftPos+arrowX(),topPos+arrowY(menu.snapshot().preview()));
        }
        if(upgrades()){
            ScreenChrome.inset(g,leftPos+8,topPos+20,200,20);
            ScreenChrome.inset(g,leftPos+8,topPos+41,200,20);
            if(upgradesPanel.hasFourthUpgradeSlot()){
                ScreenChrome.inset(g,leftPos+8,topPos+62,200,20);
                ScreenChrome.inset(g,leftPos+8,topPos+83,200,20);
            }else if(upgradesPanel.hasThirdUpgradeSlot()){
                ScreenChrome.inset(g,leftPos+8,topPos+62,200,20);
                ScreenChrome.inset(g,leftPos+8,topPos+83,200,28);
            }else{
                ScreenChrome.inset(g,leftPos+8,topPos+62,200,50);
            }
        }
        if(anchor()){
            ChunkMapWidget.draw(g,leftPos+8,topPos+22,4,ClientChunkMaps.forContainer(menu.containerId),readout.extraFlag("anchorActive"),accent());
            ScreenChrome.inset(g,leftPos+96,topPos+22,112,24);
            ScreenChrome.inset(g,leftPos+96,topPos+49,112,57);
            ScreenChrome.inset(g,leftPos+8,topPos+108,200,12);
        }
        for(int i=0;i<menu.slots.size();i++){
            var slot=menu.slots.get(i);if(!slot.isActive())continue;
            int edge=i>=MachineMenu.FIRST_PLAYER_SLOT?SLOT_EDGE:i==2||i==10||i==11||i==14||i==15?UPGRADE:i==12?PRIMAL:i==13?(menu.kind()==MachineKind.PRIMAL_REACTOR?PRIMAL:UPGRADE):i==1?accent():SLOT_EDGE;
            ScreenChrome.slot(g,leftPos+slot.x-1,topPos+slot.y-1);
            g.fill(leftPos+slot.x-1,topPos+slot.y-1,leftPos+slot.x+17,topPos+slot.y,edge);
            if(i<MachineMenu.FIRST_PLAYER_SLOT&&!slot.hasItem()) {
                var ghost=slotGhost(i);
                if(ghost!=null)ScreenChrome.icon(g,ghost,leftPos+slot.x,topPos+slot.y,
                        i==12||(i==13&&menu.kind()==MachineKind.PRIMAL_REACTOR)?PRIMAL_GHOST:ghost==UiIcon.SLOT_PRESSURE?PRESSURE_GHOST:GHOST);
            }
        }
    }
    private UiIcon slotGhost(int slot) {
        if(slot==MachineCellAccess.ANCHOR_SLOT)return UiIcon.LOCATE;
        if(disk())return UiIcon.SLOT_CELL;
        if(matrix())return slot==0||slot==1?UiIcon.ENERGY:null;
        return switch(slot) {
            case 0 -> menu.kind()==MachineKind.ANALYZER?UiIcon.SLOT_SAMPLE:(menu.kind().crystalGenerator()||reactor())?UiIcon.SLOT_FUEL:converter()?UiIcon.SLOT_SHARD:UiIcon.SLOT_INPUT;
            case 1 -> menu.kind().hasChargeSlot()?UiIcon.ENERGY:UiIcon.SLOT_OUTPUT;
            case 2 -> UiIcon.SLOT_SPEED;
            case 3 -> UiIcon.SLOT_MIX; case 4 -> UiIcon.SLOT_ADDITIVE;
            case 10 -> UiIcon.SLOT_EFFICIENCY; case 11 -> !industrial()&&menu.kind().synthesis()?UiIcon.SLOT_PRESSURE:menu.kind()==MachineKind.DECOMPOSER?UiIcon.SLOT_UPGRADE:UiIcon.SLOT_PARALLEL;
            case 12 -> UiIcon.SLOT_PRIMAL_CELL;
            case 13 -> menu.kind()==MachineKind.PRIMAL_REACTOR?UiIcon.PRIMAL:UiIcon.SLOT_LENS;
            case 14 -> UiIcon.SLOT_UPGRADE;
            default -> null;
        };
    }
    private static final Identifier PROGRESS_ARROW=Identifier.fromNamespaceAndPath("rematter","progress_arrow");
    private void arrow(GuiGraphicsExtractor g,int x,int y){
        var p=menu.progress();int fill=p.duration()>0?(int)Math.clamp(24L*p.progress()/p.duration(),0,24):0;
        g.blitSprite(RenderPipelines.GUI_TEXTURED,PROGRESS_ARROW,x,y,24,16,HIGHLIGHT);
        if(fill>0)g.blitSprite(RenderPipelines.GUI_TEXTURED,PROGRESS_ARROW,24,16,0,0,x,y,fill,16,machineAccent(menu.kind()));
    }
    @Override protected void extractLabels(GuiGraphicsExtractor g,int mx,int my){
        int titleMax=returnBtn!=null&&returnBtn.visible?W-36:W-16;
        DeviceGeneralPanel.drawTitle(g,font,readout.extraString("customName"),title,titleMax);
        if(monitoring()){monitorPanel.drawLabels(g,leftPos,topPos);return;}
        if(configuration()){
            if(driveRecovery()) {ScreenChrome.icon(g,UiIcon.WARNING,8,20,WARNING);g.text(font,ui("preserved_items"),24,24,WARNING,false);int line=0;for(var part:font.split(ui("preserved_items_hint"),190)){if(line==4)break;g.text(font,part,8,76+line++*10,MUTED,false);}return;}
            ScreenChrome.inset(g,8,130,200,78);
            if(industrial()&&settingsPanel.section()==MachineSettingsPanel.Section.STRUCTURE){
                blueprintPanel.drawBlueprintOverview(g);
                return;
            }
            ScreenChrome.icon(g,UiIcon.INFO,11,132,MUTED);g.text(font,ui("details"),29,136,MUTED,false);
            var details=industrial()?readout.structureDetails(menu.snapshot()):readout.storageDetails(menu.snapshot());
            // This is an overview; the existing panel hover exposes every detail. Keep each shown entry whole
            // and at the normal font size instead of shrinking a long route explanation into a thin line.
            int row=0;
            for(var detail:details){
                var wrapped=font.split(detail,190);if(wrapped.size()>6-row)continue;
                for(var line:wrapped)g.text(font,line,13,147+row++*10,TEXT,false);
            }
            return;
        }
        if(researching())return;
        if(!terminal()||anchor())g.text(font,tr("inventory"),MachineMenu.PLAYER_SLOTS_X-1,123,MUTED,false);
        if(upgrades()){upgradesPanel.drawUpgrades(g);return;}
        if(anchor()){upgradesPanel.drawAnchor(g);return;}
        if(machines()){drawDevices(g);return;}
        if(!main())return;
        if(passive()){drawStorage(g);return;}
        if(converter()||matrix()||reactor())return;
        if(menu.kind().passiveGenerator()){
            long liveRate=readout.extraNumber("liveGenerationRate");
            long maxRate=Math.max(1L,readout.extraNumber("passiveMaxRate")>0?readout.extraNumber("passiveMaxRate"):readout.extraNumber("generationRate"));
            int curEnergy=menu.progress().energy();
            int capEnergy=Math.max(1,menu.progress().energyCapacity());
            ScreenChrome.inset(g,24,19,184,21);
            ScreenChrome.icon(g,UiIcon.ENERGY,27,21,liveRate>0?accent():MUTED);
            text(g,ui("generator_live_rate",number(liveRate),number(maxRate)).getString(),45,24,158,liveRate>0?accent():MUTED);
            g.fill(28,35,204,38,HIGHLIGHT);
            if(liveRate>0){
                int barFill=(int)Math.clamp(liveRate*176L/maxRate,1L,176L);
                g.fill(28,35,28+barFill,38,accent());
                g.fill(28,35,28+barFill,36,tint(accent(),0.25F));
            }
            ScreenChrome.inset(g,24,42,106,18);
            text(g,Quantities.compact(curEnergy)+" / "+Quantities.compact(capEnergy)+" FE",28,47,98,TEXT);
            ScreenChrome.inset(g,156,42,52,18);
            ScreenChrome.icon(g,UiIcon.ENERGY,157,43,accent());
            text(g,tr("generator.charge_short").getString(),173,47,33,MUTED);
            ScreenChrome.inset(g,24,63,184,18);
            String envSummary=passiveEnvironmentSummary();
            text(g,envSummary,28,68,176,liveRate>0?TEXT:MUTED);
            var s=menu.snapshot();
            String status=readout.statusText().getString();
            int statusCol=s.status().equals("generating")?accent()
                    :s.status().equals("energy_full")?ACCENT
                    :List.of("paused","idle","requires_daylight").contains(s.status())?MUTED:WARNING;
            ScreenChrome.icon(g,StatusText.icon(s.status(),menu.kind()),22,85,-1);
            text(g,status,38,89,168,statusCol);
            return;
        }
        if(menu.kind().crystalGenerator()){
            long liveRate=readout.extraNumber("liveGenerationRate");
            long maxRate=readout.extraNumber("generationRate");
            long remaining=readout.extraNumber("fuelRemaining");
            long batchTotal=Math.max(readout.extraNumber("fuelBatchTotal"),remaining);
            int curEnergy=menu.progress().energy();
            int capEnergy=Math.max(1,menu.progress().energyCapacity());
            int pct=(int)Math.clamp(100L*curEnergy/capEnergy,0L,100L);
            ScreenChrome.inset(g,24,19,184,21);
            ScreenChrome.icon(g,UiIcon.ENERGY,27,21,liveRate>0?accent():MUTED);
            text(g,ui("generator_live_rate",number(liveRate),number(maxRate)).getString(),45,24,158,liveRate>0?accent():MUTED);
            g.fill(28,35,204,38,HIGHLIGHT);
            if(remaining>0&&batchTotal>0){
                int barFill=(int)Math.clamp(remaining*176L/batchTotal,1L,176L);
                g.fill(28,35,28+barFill,38,accent());
                g.fill(28,35,28+barFill,36,tint(accent(),0.25F));
            }
            ScreenChrome.inset(g,46,42,84,18);
            ScreenChrome.icon(g,UiIcon.FUEL,48,43,remaining>0?accent():MUTED);
            text(g,Quantities.compact(remaining)+" FE",65,47,62,remaining>0?TEXT:MUTED);
            ScreenChrome.inset(g,156,42,52,18);
            ScreenChrome.icon(g,UiIcon.ENERGY,157,43,accent());
            text(g,tr("generator.charge_short").getString(),173,47,33,MUTED);
            ScreenChrome.inset(g,24,63,184,18);
            text(g,Quantities.energy(Quantities.compact(curEnergy)+" / "+Quantities.compact(capEnergy)).getString()+" · "+pct+"%",28,68,176,TEXT);
            var s=menu.snapshot();
            String status=readout.statusText().getString();
            int statusCol=s.status().equals("generating")?accent()
                    :s.status().equals("energy_full")||s.status().equals("waiting_buffer_room")?ACCENT
                    :List.of("paused","idle").contains(s.status())?MUTED:WARNING;
            ScreenChrome.icon(g,StatusText.icon(s.status(),menu.kind()),22,85,-1);
            text(g,status,38,89,168,statusCol);
            return;
        }
        var s=menu.snapshot();var p=s.preview();
        if(!menu.inputRole())chips(g,p.inputs(),24,chipsY(p.inputs()));
        else if(menu.kind().decomposition()&&!p.inputs().isEmpty())chips(g,p.inputs(),inputChipsX(),chipsY(p.inputs()));
        if(!menu.slots.get(1).isActive())chips(g,p.outputs(),outputChipsX(),chipsY(p.outputs()));
        if(menu.kind()==MachineKind.ANALYZER)text(g,tr("sample_kept").getString(),24,64,90,MUTED);
        if(menu.kind()==MachineKind.PRIMAL_REACTOR){
            int stab=(int)readout.extraNumber("primalStability");
            int maxStab=(int)readout.extraNumber("primalMaxStability");
            int ox=outputChipsX();
            ScreenChrome.inset(g,ox,61,54,13);
            int inner=50;
            int fill=Math.clamp(stab*inner/PrimalReactorRecipes.MAX_STABILITY,0,inner);
            int capX=Math.clamp(maxStab*inner/PrimalReactorRecipes.MAX_STABILITY,0,inner);
            if(fill>0)g.fill(ox+2,70,ox+2+fill,72,PRIMAL);
            if(capX>0&&capX<inner)g.fill(ox+2+capX,70,ox+3+capX,72,WARNING);
            text(g,tr("primal.stability_short",stab/10).getString(),ox+2,62,50,maxStab>0?PRIMAL_LIGHT:WARNING);
        }
        ItemStack preview=outputIcon(p);
        if(!preview.isEmpty()){
            ScreenChrome.inset(g,170,42,18,18);g.fakeItem(preview,171,43);ScreenChrome.icon(g,UiIcon.PREVIEW,171,59,MUTED);
        }
        int lineMaxW=hasRightRailSlots()?164:184;
        ScreenChrome.icon(g,handPreparator()?UiIcon.CRANK:UiIcon.ENERGY,22,74,MUTED);
        String energy=handPreparator()?tr("hand_powered").getString():Quantities.energy(Quantities.compact(p.id().isEmpty()?menu.progress().energy():p.energy())).getString();
        text(g,energy,38,78,Math.min(110,lineMaxW-16),MUTED);
        if(!handPreparator()&&!p.id().isEmpty()) {
            int xx=40+Math.min(110,font.width(energy));
            int rem=22+lineMaxW-xx-16;
            if(rem>=22){ScreenChrome.icon(g,UiIcon.TIME,xx,74,MUTED);text(g,Quantities.seconds(p.ticks()),xx+16,78,rem,MUTED);}
        }
        String status=readout.statusText().getString();
        if(s.queuedBatches()>0)status+=" · "+s.queuedBatches()+" "+ui("queued").getString();else if(s.repeat())status+=" · "+ui("repeating").getString();
        int color=working(s.status())?accent():List.of("ready","idle","analyzed","analysis_complete","awaiting_request","paused").contains(s.status())?MUTED:WARNING;
        ScreenChrome.icon(g,StatusText.icon(s.status(),menu.kind()),22,85,-1);text(g,status,38,89,lineMaxW-16,color);
    }
    private static final int CHIP_STEP_X=20,CHIP_STEP_Y=19;
    private int inputChipsX(){return menu.kind().decomposition()?46:24;}
    private int arrowX(){return hasRightRailSlots()?92:menu.slots.get(1).isActive()?96:104;}
    private int outputChipsX(){return hasRightRailSlots()?128:150;}
    private int chipsY(List<MachineSnapshot.Amount> values){return values.size()>3?37:42;}
    private int arrowY(MachineSnapshot.Preview p){boolean tall=(!menu.inputRole()||menu.kind().decomposition())&&p.inputs().size()>3||!menu.slots.get(1).isActive()&&p.outputs().size()>3;return tall?47:43;}
    private void chips(GuiGraphicsExtractor g,List<MachineSnapshot.Amount> values,int x,int y){
        for(int i=0;i<Math.min(6,values.size());i++){var a=values.get(i);int xx=x+i%3*CHIP_STEP_X,yy=y+i/3*CHIP_STEP_Y;ScreenChrome.inset(g,xx,yy,18,18);substanceIcon(g,key(a.id(),a.phase()),xx+1,yy+1);if(a.available()<a.required())g.fill(xx,yy,xx+18,yy+1,WARNING);}
    }
    private void drawStorage(GuiGraphicsExtractor g){
        var s=menu.snapshot();
        if(disk()){
            for(int bay=0;bay<s.cells().size();bay++){
                var cell=s.cells().get(bay);
                var slot=menu.slots.get(menu.diskMenuSlot(bay));
                g.text(font,Integer.toString(bay+1),slot.x-(bay%2==0?7:6),slot.y+5,MUTED,false);
                int fill=cell.capacity()>0?(int)Math.clamp(16L*cell.used()/cell.capacity(),0,16):0;
                int barColor=!cell.readable()?WARNING:cell.itemId().contains("primal_cell")?PRIMAL:accent();
                g.fill(slot.x,slot.y+17,slot.x+16,slot.y+19,HIGHLIGHT);
                g.fill(slot.x,slot.y+17,slot.x+fill,slot.y+19,barColor);
            }
            text(g,Quantities.compact(s.used())+" / "+Quantities.compact(s.capacity()),8,108,68,MUTED);
        }
        if(terminal()){text(g,ui("substance").getString(),8,40,105,MUTED);text(g,ui("amount").getString(),126,40,48,MUTED);}
        if(shownEntries.isEmpty()){
            if(!menu.stock().readable())ScreenChrome.icon(g,UiIcon.WARNING,stockX(),stockY()+1,WARNING);
            text(g,tr(menu.stock().readable()?"contents_empty":"contents_unavailable").getString(),stockX()+(menu.stock().readable()?2:18),stockY()+5,stockWidth()-(menu.stock().readable()?4:20),MUTED);
        }
        String footer=driveRecovery()?ui("extra_items").getString():ui("types",menu.stock().totalTypes()).getString();
        if(menu.stock().truncated())footer+=" · "+ui("partial").getString();
        if(terminal())footer+=" · "+Quantities.compact(s.used())+" / "+Quantities.compact(s.capacity())+" u";
        int footerY=terminal()?200:disk()?102:112;
        int footerMaxW=disk()?109:166-stockX();
        ScreenChrome.icon(g,menu.stock().truncated()?UiIcon.WARNING:UiIcon.STOCK,stockX()-2,footerY-4,menu.stock().truncated()?WARNING:MUTED);
        text(g,footer,stockX()+(disk()?15:14),footerY,footerMaxW,menu.stock().truncated()?WARNING:MUTED);
        if(disk()&&readout.extraNumber("primalCapacity")>0){
            ScreenChrome.icon(g,UiIcon.PRIMAL,stockX()-2,115,PRIMAL);
            text(g,Quantities.compact(readout.extraNumber("primal"))+" / "+Quantities.compact(readout.extraNumber("primalCapacity")),stockX()+15,119,109,PRIMAL_LIGHT);
        }

    }
    private void drawDevices(GuiGraphicsExtractor g){
        if(shownDevices.isEmpty())text(g,ui("no_machines").getString(),8,48,175,MUTED);
        for(var row:deviceRows)row.draw(g);
        ScreenChrome.icon(g,menu.snapshot().network().status().equals("ready")?UiIcon.NETWORK_ONLINE:UiIcon.NETWORK_OFFLINE,6,196,-1);text(g,ui("devices_count",shownDevices.size(),menu.terminalDevices().total()).getString(),22,200,164,MUTED);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float partial){
        super.extractRenderState(g,mx,my,partial);int x=mx-leftPos,y=my-topPos;
        if(monitoring()){monitorPanel.extractRenderState(g);return;}
        if(researching()){researchPanel.extractRenderState(g,mx,my);return;}
        if(main()&&converter())converterPanel.extractRenderState(g,mx,my);
        if(main()&&matrix())matrixPanel.extractRenderState(g,mx,my);
        if(main()&&reactor())reactorPanel.extractRenderState(g,mx,my);
        if(configuration()){
            settingsPanel.extractRenderState(g,mx,my);
            if(inside(x,y,8,130,200,78)){
                if(industrial()&&settingsPanel.section()==MachineSettingsPanel.Section.STRUCTURE){
                    blueprintPanel.blueprintHoverTooltip(g,x,y,mx,my);
                }else{
                    tooltip(g,industrial()?readout.structureDetails(menu.snapshot()):readout.storageDetails(menu.snapshot()),mx,my);
                }
            }
            return;
        }
        if(search!=null&&search.visible)ScreenChrome.icon(g,UiIcon.SEARCH,leftPos+9,topPos+21,MUTED);
        if(storageList())stockBar.extractRenderState(g);else if(machines())deviceBar.extractRenderState(g);
        if(main()&&!passive()&&!converter()&&!matrix()&&!reactor()){
            if(!handPreparator()&&inside(x,y,8,19,12,56)){
                var lines=new ArrayList<Component>();
                lines.add(readout.energyLine());
                if(menu.supportsUpgradesTab())lines.add(readout.upgradeSummaryLine());
                readout.addRouteDetails(lines,menu.snapshot());
                tooltip(g,lines,mx,my);
            }
            if(menu.kind().passiveGenerator()){
                if(inside(x,y,24,19,184,21)||inside(x,y,24,42,106,18)||inside(x,y,24,63,184,18)){
                    long liveRate=readout.extraNumber("liveGenerationRate");
                    long maxRate=Math.max(1L,readout.extraNumber("passiveMaxRate")>0?readout.extraNumber("passiveMaxRate"):readout.extraNumber("generationRate"));
                    var lines=new ArrayList<Component>();
                    lines.add(readout.statusText());
                    lines.add(ui("generator_live_rate",number(liveRate),number(maxRate)));
                    lines.add(readout.energyLine());
                    lines.add(Component.literal(passiveEnvironmentSummary()));
                    lines.add(tr("passive.hint." + menu.kind().id()));
                    tooltip(g,lines,mx,my);
                }else if(inside(x,y,156,42,52,18)){
                    tooltip(g,List.of(tr("energy.charge_slot"),tr("generator.charge_slot_hint")),mx,my);
                }else if(inside(x,y,22,84,186,14)){
                    var lines=new ArrayList<Component>();
                    lines.add(readout.statusText());
                    lines.addAll(readout.storageDetails(menu.snapshot()));
                    tooltip(g,lines,mx,my);
                }
            }else if(menu.kind().crystalGenerator()){
                if(inside(x,y,24,19,184,21)||inside(x,y,46,42,84,18)||inside(x,y,24,63,184,18)){
                    long liveRate=readout.extraNumber("liveGenerationRate");
                    long maxRate=readout.extraNumber("generationRate");
                    long remaining=readout.extraNumber("fuelRemaining");
                    long batchTotal=Math.max(readout.extraNumber("fuelBatchTotal"),remaining);
                    var lines=new ArrayList<Component>();
                    lines.add(readout.statusText());
                    lines.add(ui("generator_live_rate",number(liveRate),number(maxRate)));
                    lines.add(readout.energyLine());
                    if(remaining>0&&batchTotal>0){
                        lines.add(ui("generator_remaining_detail",number(remaining),number(batchTotal)));
                    }else{
                        lines.add(ui("generator_remaining",number(remaining)));
                    }
                    tooltip(g,lines,mx,my);
                }else if(inside(x,y,156,42,52,18)){
                    tooltip(g,List.of(tr("energy.charge_slot"),tr("generator.charge_slot_hint")),mx,my);
                }else if(inside(x,y,22,84,186,14)){
                    var lines=new ArrayList<Component>();
                    lines.add(readout.statusText());
                    lines.addAll(readout.storageDetails(menu.snapshot()));
                    tooltip(g,lines,mx,my);
                }
            }else{
                var pv=menu.snapshot().preview();
                if(inside(x,y,arrowX(),arrowY(pv),24,16))tooltip(g,readout.recipeDetails(menu.snapshot()),mx,my);
                if(inside(x,y,24,85,hasRightRailSlots()?162:184,12)){var lines=new ArrayList<Component>();lines.add(readout.statusText());lines.addAll(industrial()?readout.structureDetails(menu.snapshot()):readout.storageDetails(menu.snapshot()));tooltip(g,lines,mx,my);}
                if(menu.kind()==MachineKind.PRIMAL_REACTOR&&inside(x,y,outputChipsX(),61,54,13)){
                    int stab=(int)readout.extraNumber("primalStability");
                    int maxStab=(int)readout.extraNumber("primalMaxStability");
                    int spdPct=(int)readout.extraNumber("primalSpeedPct");
                    int yldPct=(int)readout.extraNumber("primalYieldPct");
                    tooltip(g,List.of(
                            tr("primal.stability_detail",stab/10,maxStab/10),
                            tr("primal.stability_bonus",String.format(Locale.US,"%.2f",(spdPct>0?spdPct:100)/100.0),yldPct),
                            tr("primal.stability_hint")),mx,my);
                }
                if(inside(x,y,170,42,18,33)&&!outputIcon(pv).isEmpty())tooltip(g,List.of(tr("result_preview_detail",pv.outputCount(),outputIcon(pv).getHoverName()),tr("result_preview_hint")),mx,my);
                if(!menu.inputRole())tooltipChips(g,pv.inputs(),24,chipsY(pv.inputs()),x,y,mx,my);
                else if(menu.kind().decomposition()&&!pv.inputs().isEmpty())tooltipChips(g,pv.inputs(),inputChipsX(),chipsY(pv.inputs()),x,y,mx,my);
                if(!menu.slots.get(1).isActive())tooltipChips(g,pv.outputs(),outputChipsX(),chipsY(pv.outputs()),x,y,mx,my);
            }
        }
        if (upgrades()) upgradesPanel.upgradeTooltip(g, x, y, mx, my);
        if (anchor()) upgradesPanel.anchorTooltip(g, x, y, mx, my);
        if(main()||upgrades()||anchor())for(int i=0;i<MachineMenu.FIRST_PLAYER_SLOT;i++){var slot=menu.slots.get(i);if(!slot.isActive()||slot.hasItem()||!inside(x,y,slot.x,slot.y,16,16))continue;
            List<Component> lines=i==2?upgradesPanel.speedSlotDetails():i==10?upgradesPanel.efficiencySlotDetails()
                    :i==11&&!industrial()&&menu.kind()==MachineKind.DEEP_EXTRACTOR?List.of(Component.translatable("item.rematter.extraction_focus_upgrade"),tr("focus_upgrade_hint"))
                    :i==11&&!industrial()&&menu.kind()==MachineKind.DECOMPOSER?List.of(Component.translatable("item.rematter.enrichment_upgrade"),tr("enrichment_upgrade_hint"))
                    :i==11&&!industrial()&&menu.kind().synthesis()?List.of(Component.translatable("item.rematter.pressure_module"),tr("pressure_upgrade_hint"))
                    :i==11?List.of(ui("parallel"),tr("parallel_upgrade_hint"))
                    :i==14&&menu.kind()==MachineKind.INDUSTRIAL_DECOMPOSER?List.of(Component.translatable("item.rematter.enrichment_upgrade"),tr("enrichment_upgrade_hint"))
                    :i==14?List.of(Component.translatable("item.rematter.mass_compression_upgrade"),tr("mass_compression_hint"))
                    :i==15?List.of(Component.translatable("item.rematter.anchor_upgrade"),ui(industrial()?"anchor_multiblock_note":"anchor_machine_note"))
                    :i==13&&menu.kind()==MachineKind.TRANSMUTATION_REACTOR?List.of(tr("transmutation_focus_slot"),tr("transmutation_focus_hint"))
                    :i==13&&menu.kind()==MachineKind.PRIMAL_REACTOR?List.of(tr("primal.seed_slot"),tr("primal.seed_hint"))
                    :i==12?List.of(ui("primal_cell"))
                    :i==13?List.of(ui("discovery_lens"))
                    :matrix()?List.of(tr(i==0?"matrix.discharge_slot":"matrix.charge_slot"))
                    :i==1&&menu.kind().hasChargeSlot()?List.of(tr("energy.charge_slot"),tr("generator.charge_slot_hint"))
                    :List.of(tr(i==1?"output":i==3?"mix_slot":i==4?"additive_slot":disk()?"disk_slot":menu.kind()==MachineKind.ANALYZER?"sample":(menu.kind().crystalGenerator()||reactor())?"fuel_slot":converter()?"primal_source_slot":"input"));
            tooltip(g,lines,mx,my);}
        if(main()&&disk()&&(inside(x,y,8,105,70,14)||readout.extraNumber("primalCapacity")>0&&inside(x,y,80,115,128,16)))tooltip(g,readout.storageDetails(menu.snapshot()),mx,my);
    }
    private void action(MachineActionPayload.Action action,String target,long amount){ClientPacketDistributor.sendToServer(new MachineActionPayload(menu.containerId,action,target,amount));}
    private void cycleLeachingMode(){
        if(menu.kind()!=MachineKind.INDUSTRIAL_DECOMPOSER)return;
        var cur=OreProcessing.LeachingMode.load(readout.extraString("leachingMode")).clamp(true);
        action(MachineActionPayload.Action.SET_LEACHING_MODE,cur.next(true).id(),0);
    }
    void tooltipChips(GuiGraphicsExtractor g,List<MachineSnapshot.Amount> values,int xx,int yy,int x,int y,int mx,int my){for(int i=0;i<Math.min(6,values.size());i++)if(inside(x,y,xx+i%3*CHIP_STEP_X,yy+i/3*CHIP_STEP_Y,18,18)){var a=values.get(i);var key=key(a.id(),a.phase());var lines=key==null?new ArrayList<Component>():new ArrayList<>(SubstanceDetails.tooltip(new SubstanceDetails.Hover(key,a.required()),true));lines.add(tr("preview_input",name(a),SubstanceNames.phase(a.phase()),number(a.required()),number(a.available())));tooltip(g,lines,mx,my);}}
    @Override public Optional<SubstanceDetails.Hover> substanceAt(double x,double y){
        if(monitoring())return monitorPanel.substanceAt(x,y);
        if(storageList())for(var row:stockRows)if(row.visible&&row.entry!=null&&inside(x,y,row.getX(),row.getY(),row.getWidth(),row.getHeight())){var key=key(row.entry.id(),row.entry.phase());if(key!=null)return Optional.of(new SubstanceDetails.Hover(key,row.entry.amount()));}
        if(main()&&!passive()&&!converter()&&!matrix()&&!reactor()&&!menu.kind().generator()){
            var pv=menu.snapshot().preview();
            var input=!menu.inputRole()?chipAt(pv.inputs(),24,chipsY(pv.inputs()),x-leftPos,y-topPos)
                    :(menu.kind().decomposition()&&!pv.inputs().isEmpty()?chipAt(pv.inputs(),inputChipsX(),chipsY(pv.inputs()),x-leftPos,y-topPos):Optional.<SubstanceDetails.Hover>empty());
            if(input.isPresent())return input;
            if(!menu.slots.get(1).isActive())return chipAt(pv.outputs(),outputChipsX(),chipsY(pv.outputs()),x-leftPos,y-topPos);
        }
        return Optional.empty();
    }
    static Optional<SubstanceDetails.Hover> chipAt(List<MachineSnapshot.Amount> values,int left,int top,double x,double y){for(int i=0;i<Math.min(6,values.size());i++)if(inside(x,y,left+i%3*CHIP_STEP_X,top+i/3*CHIP_STEP_Y,18,18)){var a=values.get(i);var key=key(a.id(),a.phase());if(key!=null)return Optional.of(new SubstanceDetails.Hover(key,a.required()));}return Optional.empty();}
    @Override public Rect2i substancePanelBounds(){return new Rect2i(leftPos,topPos,imageWidth,imageHeight);}
    @Override public int substanceAccent(){return accent();}
    static boolean inside(double x,double y,int xx,int yy,int w,int h){return x>=xx&&x<xx+w&&y>=yy&&y<yy+h;}
    private void tooltip(GuiGraphicsExtractor g,List<Component> lines,int x,int y){if(!lines.isEmpty())g.setComponentTooltipForNextFrame(font,lines,x,y);}

    static List<Component> structureHintDetails(StructureHintPayload hint, boolean previewEnabled) {
        return MachineReadout.structureHintDetails(hint, previewEnabled);
    }

    private static Component stockTooltip(MachineSnapshot.Entry e, String label) {
        var key=key(e.id(),e.phase());
        return key==null?Component.literal(label+"\n"+e.id()):SubstanceDetails.joined(SubstanceDetails.tooltip(new SubstanceDetails.Hover(key,e.amount()),true));
    }
    private static SubstanceKey key(String id,String phase) {
        try { return new SubstanceKey(SubstanceId.parse(id),Phase.valueOf(phase.toUpperCase(Locale.ROOT))); }
        catch(IllegalArgumentException invalid) { return null; }
    }
    private static void substanceIcon(GuiGraphicsExtractor g,SubstanceKey key,int x,int y) {
        if(key!=null)SubstanceIcon.draw(g,x,y,key);
        else ScreenChrome.icon(g,UiIcon.UNKNOWN,x,y,MUTED);
    }
    private static int phaseColor(String phase) {return switch(phase){case "liquid"->LIQUID;case "gas"->GAS;default->WARNING;};}
    private void text(GuiGraphicsExtractor g,String v,int x,int y,int width,int color){ScreenChrome.text(g,font,v,x,y,width,color);}
    private ItemStack outputIcon(MachineSnapshot.Preview p){try{Identifier id=Identifier.parse(p.outputId());if(p.outputKind().equals("item")&&BuiltInRegistries.ITEM.containsKey(id))return new ItemStack(BuiltInRegistries.ITEM.getValue(id));if(p.outputKind().equals("fluid")&&BuiltInRegistries.FLUID.containsKey(id))return new ItemStack(BuiltInRegistries.FLUID.getValue(id).getBucket());}catch(RuntimeException ignored){}return ItemStack.EMPTY;}
    private static String matter(long v){return Quantities.matter(Quantities.compact(v)).getString();}
    private static MutableComponent joined(Component first,Component second){return Component.translatable("screen.rematter.joined",first,second);}
    private String formatMultiplier(int percent){
        Locale locale=minecraft!=null?minecraft.getLanguageManager().getJavaLocale():Locale.ROOT;
        return String.format(locale,"%.2f",(percent>0?percent:100)/100.0);
    }
    private String passiveEnvironmentSummary(){
        String pKey=readout.extraString("passivePrimaryKey");
        int pVal=(int)readout.extraNumber("passivePrimaryValue");
        String sKey=readout.extraString("passiveSecondaryKey");
        int sPct=(int)readout.extraNumber("passiveSecondaryPercent");
        return switch(menu.kind()){
            case THERMAL_GRADIENT_GENERATOR -> {
                String heat=Component.translatable("screen.rematter.passive.factor."+(pKey.isEmpty()?"heat_none":pKey)).getString();
                String cool=Component.translatable("screen.rematter.passive.factor."+(sKey.isEmpty()?"cool_air":sKey)).getString();
                yield Component.translatable("screen.rematter.passive.summary.thermal",heat,cool,formatMultiplier(sPct)).getString();
            }
            case PHOTOVOLTAIC_GENERATOR -> {
                String weather=Component.translatable("screen.rematter.passive.factor."+(sKey.isEmpty()?"weather_clear":sKey)).getString();
                yield Component.translatable("screen.rematter.passive.summary.solar",pVal,weather).getString();
            }
            case WIND_GENERATOR -> {
                String weather=Component.translatable("screen.rematter.passive.factor."+(sKey.isEmpty()?"weather_clear":sKey)).getString();
                yield Component.translatable("screen.rematter.passive.summary.wind",pVal,weather,formatMultiplier(sPct)).getString();
            }
            case RESONANCE_GENERATOR -> {
                int maxOres=(int)readout.extraNumber("passiveMaxOres");
                int range=(int)readout.extraNumber("passiveRange");
                if(maxOres<=0)maxOres=dev.latrox.rematter.content.generation.PassiveGenerators.RESONANCE_BASE_MAX_ORES;
                if(range<=0)range=dev.latrox.rematter.content.generation.PassiveGenerators.RESONANCE_RANGE;
                if("resonance_ore".equals(pKey))yield Component.translatable("screen.rematter.passive.summary.resonance_ore",pVal,maxOres,range).getString();
                if("resonance_void".equals(pKey)){
                    int voidRate=(int)readout.extraNumber("passiveEndVoidRate");
                    if(voidRate<=0)voidRate=dev.latrox.rematter.content.generation.PassiveGenerators.RESONANCE_END_VOID_RATE;
                    yield Component.translatable("screen.rematter.passive.summary.resonance_void",number(voidRate)).getString();
                }
                yield Component.translatable("screen.rematter.passive.factor.resonance_none",range).getString();
            }
            default -> "";
        };
    }

    private final class StockRow extends Button {
        private MachineSnapshot.Entry entry;
        StockRow(){super(Button.builder(Component.empty(),b->{var row=(StockRow)b;if(row.entry!=null)toggleFavorite(row.entry);}).bounds(leftPos+8,topPos+50,174,18));}
        @Override public void onPress(net.minecraft.client.input.InputWithModifiers input){
            if(entry==null)return;
            if(terminal()&&input.hasShiftDown()&&(entry.phase().equals("liquid")||entry.phase().equals("gas"))){
                ClientPacketDistributor.sendToServer(new TerminalCanisterActionPayload(menu.containerId,entry.id(),entry.phase(),false));
                return;
            }
            toggleFavorite(entry);
        }
        void show(MachineSnapshot.Entry value){
            entry=value;if(value==null)return;setMessage(name(value));
            MutableComponent tip=stockTooltip(value,name(value).getString()).copy().append("\n").append(ui("favorite_toggle"));
            if(terminal()&&(value.phase().equals("liquid")||value.phase().equals("gas")))tip.append("\n").append(tr("terminal.fill_canister_hint"));
            setTooltip(Tooltip.create(tip));
        }
        @Override protected void extractContents(GuiGraphicsExtractor g,int mx,int my,float partial){if(entry==null)return;ScreenChrome.raised(g,getX(),getY(),getWidth(),18,isHoveredOrFocused(),true);substanceIcon(g,key(entry.id(),entry.phase()),getX()+1,getY()+1);int amountWidth=Math.min(43,getWidth()/3);String amount=Quantities.compact(entry.amount());int right=getX()+getWidth()-17;g.text(font,amount,right-font.width(amount),getY()+5,accent(),false);if(!disk()||font.width(name(entry))<=getWidth()-amountWidth-40)text(g,name(entry).getString(),getX()+21,getY()+5,getWidth()-amountWidth-(disk()?40:38),entry.known()?TEXT:WARNING);ScreenChrome.icon(g,favorite(entry.key())?UiIcon.STAR:UiIcon.STAR_OUTLINE,getX()+getWidth()-16,getY()+1,favorite(entry.key())?accent():MUTED);}
    }
    private final class DeviceRow {
        private TerminalDevicesPayload.Device device;
        private final DarkButton open=DarkButton.icon(UiIcon.OPEN,ui("open"),tr("terminal.return_hint"),leftPos+161,topPos+42,18,18,b->deviceAction(device,TerminalDeviceActionPayload.Action.OPEN));
        private final DarkButton queue=DarkButton.icon(UiIcon.QUEUE_ADD,ui("queue_one"),tr("add_batch_hint"),leftPos+141,topPos+42,18,18,b->deviceAction(device,TerminalDeviceActionPayload.Action.QUEUE_BATCH));
        private final DarkButton cancel=DarkButton.icon(UiIcon.CANCEL,tr("cancel_job"),tr("cancel_job_hint"),leftPos+121,topPos+42,18,18,b->deviceAction(device,TerminalDeviceActionPayload.Action.CANCEL_JOB));
        private int y;
        DeviceRow(){int a=accent();open.setAccent(a);queue.setAccent(a);cancel.setAccent(a);}
        void show(TerminalDevicesPayload.Device value,int y){
            device=value;this.y=y;
            open.visible=open.active=value!=null;
            queue.visible=value!=null;queue.active=value!=null&&value.canQueue();
            boolean cancellable=value!=null&&(value.queuedBatches()>0||value.progress()>0||value.workingBatches()>0);
            cancel.visible=cancel.active=cancellable;
            open.setY(y+3);queue.setY(y+3);cancel.setY(y+3);
            if(value!=null){
                MutableComponent tip=value.customName().isEmpty()
                        ? Component.translatable("block.rematter."+value.kind().id()).copy()
                        : Component.literal(value.customName()).append("\n").append(Component.translatable("block.rematter."+value.kind().id()));
                String loc=value.dimensionId()+" · "+value.position().toShortString();
                open.setTooltip(Tooltip.create(tip.append("\n").append(Component.literal(loc)).append("\n").append(ui("open_hint"))));
            }
        }
        void draw(GuiGraphicsExtractor g){if(device==null)return;int yy=y-topPos;int textW=cancel.visible?92:110;String baseTitle=device.customName().isEmpty()?Component.translatable("block.rematter."+device.kind().id()).getString():device.customName();String dimTag=CustomNames.shortDimensionLabel(device.dimensionId());String titleStr=dimTag.isEmpty()?baseTitle:"["+dimTag+"] "+baseTitle;ScreenChrome.icon(g,StatusText.icon(device.status(),device.kind()),9,yy+6,-1);text(g,titleStr,27,yy+3,textW,TEXT);String status=StatusText.of(device.status(),0,0).getString();if(device.queuedBatches()>0)status+=" · "+device.queuedBatches()+" "+ui("queued").getString();text(g,status,27,yy+15,textW,working(device.status())?machineAccent(device.kind()):MUTED);if(device.duration()>0)g.fill(11,yy+25,11+(int)(126L*device.progress()/device.duration()),yy+26,machineAccent(device.kind()));}
    }
}
