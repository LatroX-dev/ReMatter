package dev.latrox.rematter.client;

import dev.latrox.rematter.chemistry.*;
import dev.latrox.rematter.client.ui.DarkButton;
import dev.latrox.rematter.client.ui.ScrollBar;
import dev.latrox.rematter.client.ui.ScrollModel;
import dev.latrox.rematter.client.ui.UiMetrics;
import dev.latrox.rematter.content.MachineChoices;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.MachineMenu;
import dev.latrox.rematter.content.MachineSnapshot;
import dev.latrox.rematter.network.ClientChemistry;
import dev.latrox.rematter.network.SelectProcessPayload;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;
import java.util.stream.Stream;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;

/** One searchable, scrollable recipe list and its complete material preview. Selection sends only a recipe ID. */
public final class ProcessSelectionScreen extends SubstanceScreenLayer {
    private static final int PAPER=UiPalette.TEXT,MUTED=UiPalette.MUTED;
    private static final int RESULT_PITCH=18,MATERIAL_PITCH=22;
    private final MachineMenu menu;
    private final int accent;
    private final ScrollModel results=new ScrollModel(7),materials=new ScrollModel(4);
    private final ScrollBar resultBar=new ScrollBar(results),materialBar=new ScrollBar(materials);
    private final List<ProductButton> resultButtons=new ArrayList<>();
    private final Map<String,ItemStack> icons=new HashMap<>();
    private ChemistryRegistry registry;
    private net.minecraft.locale.Language language;
    private List<ProcessPresentation.Product> products=List.of(),filtered=List.of();
    private List<MaterialRow> rows=List.of();
    private ProcessPresentation.Product rowsProduct,focusedProduct;
    private boolean rowsEffective;
    private MachineSnapshot rowsSnapshot;
    private MachineMenu.Stock rowsStock;
    private boolean materialsFocused;
    private List<ProcessPresentation.Product> focusLookupList;
    private String focusedId="",focusLookupId="",lastClickedId="";
    private EditBox search;
    private DarkButton confirm,clear,knownTab,lockedTab,craftableTab,routeBtn;
    private final Map<SynthesizerCategory,DarkButton> categoryTabs=new java.util.EnumMap<>(SynthesizerCategory.class);
    private SynthesizerCategory selectedCategory=SynthesizerCategory.ALL;
    private boolean showLocked,onlyCraftable;
    private com.google.gson.JsonObject knowledgeView,stockExtrasSource;
    private MachineMenu.Stock stockFallbackSource;
    private long stockFallbackCapacity=-1L;
    private SynthesizerCategory.StockState stockState=SynthesizerCategory.StockState.SYNCING;
    private Map<SubstanceKey,Long> stockCache=Map.of();
    private int left,top,panelWidth,panelHeight,resultsX,resultsWidth,resultsTop,detailX,detailWidth,footerY,ingredientTop;

    public ProcessSelectionScreen(MachineMenu menu) {
        super(Component.translatable("screen.rematter.choose_recipe"));this.menu=menu;this.accent=UiPalette.machineAccent(menu.kind());
    }
    private static Component tr(String key,Object... args){return Component.translatable("screen.rematter.recipes."+key,args);}

    @Override protected void init() {
        rememberLayout();
        boolean synth=menu.kind().synthesis();
        panelWidth=Math.min(synth?UiMetrics.SYNTH_PICKER_WIDTH:UiMetrics.PICKER_WIDTH,width-12);
        panelHeight=Math.min(synth?UiMetrics.SYNTH_PICKER_HEIGHT:UiMetrics.PICKER_HEIGHT,height-12);
        left=(width-panelWidth)/2;top=(height-panelHeight)/2;
        resultsX=left+8;resultsWidth=(panelWidth-36)/2;
        var catLayout=SynthesizerCategory.layoutForWidth(resultsWidth);
        resultsTop=top+(synth?60+catLayout.totalHeight():42);
        detailX=resultsX+resultsWidth+6;detailWidth=left+panelWidth-8-detailX;
        footerY=top+panelHeight-24;ingredientTop=top+45;
        results.setVisibleRows(Math.max(1,(footerY-resultsTop-6)/RESULT_PITCH));
        materials.setVisibleRows(Math.max(1,(footerY-ingredientTop-30)/MATERIAL_PITCH));
        String query=search==null?"":search.getValue();
        search=addRenderableWidget(new EditBox(font,resultsX+18,top+25,resultsWidth-40,12,tr("search")));
        search.setMaxLength(128);search.setBordered(false);search.setTextColor(PAPER);
        search.setHint(tr("search").copy().withStyle(style->style.withColor(MUTED&0xffffff)));
        search.setValue(query);search.setResponder(value->{results.reset();filter();});
        clear=addRenderableWidget(DarkButton.icon(UiIcon.CLEAR,tr("clear_search"),tr("clear_search_hint"),
                resultsX+resultsWidth-18,top+20,18,18,b->search.setValue("")));
        categoryTabs.clear();
        knownTab=lockedTab=craftableTab=null;
        if(synth){
            knownTab=addRenderableWidget(DarkButton.icon(UiIcon.UNLOCKED,tr("known"),tr("known_hint"),resultsX,top+40,18,16,b->{showLocked=false;results.reset();filter();}));
            lockedTab=addRenderableWidget(DarkButton.icon(UiIcon.LOCKED,tr("locked"),tr("locked_hint"),resultsX+20,top+40,18,16,b->{showLocked=true;results.reset();filter();}));
            craftableTab=addRenderableWidget(DarkButton.icon(UiIcon.STOCK,tr("craftable"),tr("craftable_hint"),resultsX+42,top+40,18,16,b->{onlyCraftable=!onlyCraftable;results.reset();filter();}));
            knownTab.setAccent(accent);lockedTab.setAccent(accent);craftableTab.setAccent(accent);
            var categories=SynthesizerCategory.values();
            for(int i=0;i<categories.length;i++){
                var category=categories[i];
                var btn=addRenderableWidget(DarkButton.icon(category.icon(),tr(category.labelKey()),tr(category.hintKey()),
                        resultsX+catLayout.xOffset(i),top+58+catLayout.yOffset(i),catLayout.buttonWidth(),catLayout.buttonHeight(),
                        b->{selectedCategory=category;results.reset();filter();}));
                btn.setAccent(accent);
                categoryTabs.put(category,btn);
            }
        }
        resultButtons.clear();
        for(int row=0;row<results.visibleRows();row++) {
            int index=row;
            resultButtons.add(addRenderableWidget(new ProductButton(Button.builder(Component.empty(),b->focusResult(index))
                    .bounds(resultsX,resultsTop+row*RESULT_PITCH,resultsWidth-7,RESULT_PITCH))));
        }
        routeBtn=null;
        confirm=addRenderableWidget(DarkButton.labelIcon(UiIcon.CONFIRM,tr("use"),tr("use_hint"),detailX,footerY,synth?detailWidth-72:detailWidth-52,18,b->selectFocused()));
        if(synth){
            routeBtn=addRenderableWidget(DarkButton.icon(UiIcon.LOCATE,Component.translatable("screen.rematter.route.open"),
                    Component.translatable("screen.rematter.route.open_hint"),detailX+detailWidth-70,footerY,18,18,b->openFocusedRoute()));
            routeBtn.setAccent(accent);
        }
        var close=addRenderableWidget(DarkButton.labelIcon(UiIcon.CANCEL,tr("close"),tr("close_hint"),detailX+detailWidth-48,footerY,48,18,b->onClose()));
        confirm.setAccent(accent);clear.setAccent(accent);close.setAccent(accent);
        resultBar.setBounds(resultsX+resultsWidth-5,resultsTop,5,results.visibleRows()*RESULT_PITCH);
        materialBar.setBounds(detailX+detailWidth-5,ingredientTop,5,materials.visibleRows()*MATERIAL_PITCH);
        loadChoices();
    }

    private void loadChoices() {
        language=net.minecraft.locale.Language.getInstance();registry=ClientChemistry.current();
        MachineKind kind=menu.kind();
        products=MachineChoices.forKind(kind,registry).stream()
                .map(choice->ProcessPresentation.resolve(registry,kind,choice.id(),choice.name()))
                .flatMap(java.util.Optional::stream).toList();
        icons.clear();rowsProduct=null;
        if(focusedId.isEmpty())focusedId=menu.snapshot().selectedId();
        filter();
    }
    private Map<SubstanceKey,Long> availableStock() {
        var extras=menu.extras();
        var fallbackStock=menu.stock();
        long fallbackCap=menu.snapshot().capacity();
        boolean useFallback=extras.has("researchEnabled")&&!extras.has("synthesisStockReady");
        if(extras!=stockExtrasSource||(useFallback&&(fallbackStock!=stockFallbackSource||fallbackCap!=stockFallbackCapacity))) {
            stockExtrasSource=extras;
            stockFallbackSource=fallbackStock;
            stockFallbackCapacity=fallbackCap;
            if(!extras.has("synthesisStockReady")) {
                if(!useFallback) {
                    stockState=SynthesizerCategory.StockState.SYNCING;
                    stockCache=Map.of();
                } else if(fallbackCap<=0L) {
                    stockState=SynthesizerCategory.StockState.NO_STORAGE;
                    stockCache=Map.of();
                } else {
                    stockState=fallbackStock.complete()?SynthesizerCategory.StockState.COMPLETE:SynthesizerCategory.StockState.PARTIAL;
                    Map<SubstanceKey,Long> built=new HashMap<>();
                    for(var entry:fallbackStock.entries()) {
                        var k=key(entry.id(),entry.phase());
                        if(k!=null)built.put(k,entry.amount());
                    }
                    stockCache=built;
                }
            } else if(!extras.get("synthesisStockReady").getAsBoolean()) {
                stockState=SynthesizerCategory.StockState.NO_STORAGE;
                stockCache=Map.of();
            } else {
                boolean complete=!extras.has("synthesisStockComplete")||extras.get("synthesisStockComplete").getAsBoolean();
                stockState=complete?SynthesizerCategory.StockState.COMPLETE:SynthesizerCategory.StockState.PARTIAL;
                Map<SubstanceKey,Long> built=new HashMap<>();
                if(extras.has("synthesisStock")&&extras.get("synthesisStock").isJsonObject()) {
                    for(var entry:extras.getAsJsonObject("synthesisStock").entrySet()) {
                        int sep=entry.getKey().lastIndexOf('|');
                        if(sep<=0)continue;
                        var k=key(entry.getKey().substring(0,sep),entry.getKey().substring(sep+1));
                        if(k!=null)built.put(k,entry.getValue().getAsLong());
                    }
                }
                stockCache=built;
            }
        }
        return stockCache;
    }

    private void filter() {
        String query=search.getValue().strip().toLowerCase(Locale.ROOT);
        boolean synth=menu.kind().synthesis();
        Map<SubstanceKey,Long> available=synth&&onlyCraftable?availableStock():Map.of();
        SynthesizerCategory.StockState currentStockState=synth&&onlyCraftable?stockState:SynthesizerCategory.StockState.COMPLETE;
        filtered=products.stream()
                .filter(product->!synth||known(product)!=showLocked)
                .filter(product->!synth||selectedCategory.matches(product))
                .filter(product->!synth||!onlyCraftable||SynthesizerCategory.isCraftable(product,available,currentStockState))
                .filter(product->product.name().toLowerCase(Locale.ROOT).contains(query)
                        ||product.id().toLowerCase(Locale.ROOT).contains(query)
                        ||Stream.concat(product.inputs().keySet().stream(),product.outputs().keySet().stream())
                            .anyMatch(key->SubstanceLabels.matchesSymbol(SubstanceLabels.iconLabel(key.id()),query)))
                .toList();
        results.setSize(filtered.size());
        int selected=-1;
        for(int i=0;i<filtered.size();i++)if(filtered.get(i).id().equals(focusedId)){selected=i;break;}
        results.select(Math.max(0,selected));
        focusedId=filtered.isEmpty()?"":filtered.get(results.selected()).id();
        materials.reset();refreshResults();
    }
    private void refreshResults() {
        for(int row=0;row<resultButtons.size();row++) {
            int index=results.offset()+row;
            var button=resultButtons.get(row);button.setProduct(index<filtered.size()?filtered.get(index):null);
            button.visible=button.active=button.product!=null;
        }
        confirm.active=focused()!=null&&(!menu.kind().synthesis()||known(focused()));
        if(routeBtn!=null)routeBtn.active=focused()!=null;
        if(knownTab!=null){knownTab.setSelected(!showLocked);lockedTab.setSelected(showLocked);}
        if(craftableTab!=null){craftableTab.setSelected(onlyCraftable);}
        for(var entry:categoryTabs.entrySet()){entry.getValue().setSelected(entry.getKey()==selectedCategory);}
        clear.visible=!search.getValue().isEmpty();
    }
    private ProcessPresentation.Product focused() {
        if(filtered!=focusLookupList||!focusedId.equals(focusLookupId)) {
            focusLookupList=filtered;focusLookupId=focusedId;
            focusedProduct=filtered.stream().filter(p->p.id().equals(focusedId)).findFirst().orElse(null);
        }
        return focusedProduct;
    }
    private void openFocusedRoute() {
        var product=focused();
        if(product==null)return;
        String id=product.id();
        if(id.startsWith(MachineChoices.FLUID_PREFIX)) {
            ClientRouteContext.open(menu,dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind.SYNTHESIS_FLUID,
                    id.substring(MachineChoices.FLUID_PREFIX.length()),"",1);
        } else {
            ClientRouteContext.open(menu,dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM,id,"",1);
        }
    }
    private void focusResult(int row) {
        int index=results.offset()+row;
        if(index>=filtered.size())return;
        materialsFocused=false;
        results.select(index);focusedId=filtered.get(index).id();materials.reset();refreshResults();
    }
    private void selectFocused() {
        if(focused()!=null&&(!menu.kind().synthesis()||known(focused()))&&minecraft.player!=null&&minecraft.player.containerMenu==menu) {
            ClientPacketDistributor.sendToServer(new SelectProcessPayload(menu.containerId,focusedId));onClose();
        }
    }
    @Override public void tick() {
        if(minecraft.player==null||minecraft.player.containerMenu!=menu){onClose();return;}
        if(menu.kind().synthesis()&&knowledgeView!=menu.extras()){knowledgeView=menu.extras();filter();}
        if(menu.kind().synthesis()&&onlyCraftable&&menu.extras().has("researchEnabled")&&!menu.extras().has("synthesisStockReady")
                &&(menu.stock()!=stockFallbackSource||menu.snapshot().capacity()!=stockFallbackCapacity)){filter();}
        if(registry!=ClientChemistry.current()||language!=net.minecraft.locale.Language.getInstance())loadChoices();
    }
    @Override public boolean isPauseScreen(){return false;}

    @Override public boolean mouseScrolled(double x,double y,double dx,double dy) {
        if(inside(x,y,resultsX,resultsTop,resultsWidth,results.visibleRows()*RESULT_PITCH)) {
            lastClickedId="";results.wheel(dy);refreshResults();return true;
        }
        if(inside(x,y,detailX,ingredientTop,detailWidth,materials.visibleRows()*MATERIAL_PITCH)) {
            materials.wheel(dy);return true;
        }
        return super.mouseScrolled(x,y,dx,dy);
    }
    @Override public boolean mouseClicked(MouseButtonEvent event,boolean doubleClick) {
        if(TextInputFocus.clickSearchInset(this,search,event,resultsX,top+20,resultsWidth,18)){materialsFocused=false;lastClickedId="";return true;}
        TextInputFocus.beforeMouseClick(this,event);
        if(event.button()==1){var hovered=substanceAt(event.x(),event.y());if(hovered.isPresent()){SubstanceDetails.open(hovered.get(),accent);return true;}}
        if(resultBar.mouseClicked(event.x(),event.y(),event.button())){materialsFocused=false;lastClickedId="";refreshResults();return true;}
        if(materialBar.mouseClicked(event.x(),event.y(),event.button())){materialsFocused=true;setFocused(null);lastClickedId="";return true;}
        materialsFocused=inside(event.x(),event.y(),detailX,ingredientTop,detailWidth,materials.visibleRows()*MATERIAL_PITCH);
        String clicked="";
        if(event.button()==0&&inside(event.x(),event.y(),resultsX,resultsTop,resultsWidth-7,results.visibleRows()*RESULT_PITCH)) {
            int index=results.offset()+(int)((event.y()-resultsTop)/RESULT_PITCH);
            if(index<filtered.size())clicked=filtered.get(index).id();
        }
        boolean repeat=!clicked.isEmpty()&&clicked.equals(lastClickedId);
        boolean handled=super.mouseClicked(event,doubleClick);lastClickedId=clicked;
        if(handled&&doubleClick&&repeat)selectFocused();
        if(materialsFocused&&!handled)setFocused(null);
        return handled||materialsFocused;
    }
    @Override public boolean mouseDragged(MouseButtonEvent event,double dx,double dy) {
        if(resultBar.mouseDragged(event.x(),event.y())){refreshResults();return true;}
        if(materialBar.mouseDragged(event.x(),event.y()))return true;
        return super.mouseDragged(event,dx,dy);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        boolean dragged=resultBar.mouseReleased()|materialBar.mouseReleased();
        return super.mouseReleased(event)||dragged;
    }
    @Override public boolean keyPressed(KeyEvent event) {
        if(event.isEscape()){onClose();return true;}
        int key=event.key();
        if(key==257||key==335){selectFocused();return true;}
        boolean pageKey=key==266||key==267;
        if(materialsFocused||event.hasShiftDown()&&pageKey) {
            switch(key) {
                case 265 -> materials.scroll(-1);
                case 264 -> materials.scroll(1);
                case 266 -> materials.scroll(-materials.visibleRows());
                case 267 -> materials.scroll(materials.visibleRows());
                case 268 -> materials.setOffset(0);
                case 269 -> materials.setOffset(materials.maxOffset());
                default -> { return super.keyPressed(event); }
            }
            return true;
        }
        boolean listKey=key==264||key==265||key==266||key==267||(!search.isFocused()&&(key==268||key==269));
        if(listKey&&results.key(key)) {
            focusedId=results.selected()<0?"":filtered.get(results.selected()).id();materials.reset();refreshResults();return true;
        }
        if(search.canConsumeInput()) {
            if(search.keyPressed(event))return true;
            if(key!=258)return true; // Character input arrives separately; do not forward inventory/drop hotkeys.
        }
        return super.keyPressed(event);
    }
    @Override public boolean charTyped(CharacterEvent event) {
        if(search!=null&&search.isFocused())return search.charTyped(event);
        return super.charTyped(event);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor g,int mouseX,int mouseY,float partialTick) {
        refreshResults();
        ScreenChrome.panel(g,left,top,panelWidth,panelHeight);
        g.fill(left+8,top+17,left+panelWidth-8,top+18,UiPalette.BORDER);
        g.fill(left+8,top+17,left+56,top+18,UiPalette.machineAccent(menu.kind()));
        ScreenChrome.icon(g,UiIcon.RECIPE,left+6,top+1,accent);
        ScreenChrome.text(g,font,title.getString(),left+24,top+5,panelWidth-32,PAPER);
        ScreenChrome.inset(g,resultsX,top+20,resultsWidth,18);
        ScreenChrome.icon(g,UiIcon.SEARCH,resultsX+1,top+21,MUTED);
        ScreenChrome.inset(g,detailX,top+20,detailWidth,footerY-top-24);
        if(menu.kind().synthesis()&&resultsWidth>=80){
            String filterBadge=onlyCraftable&&stockState==SynthesizerCategory.StockState.PARTIAL
                    ?tr("stock_partial").getString()
                    :tr(selectedCategory.labelKey()).getString();
            ScreenChrome.text(g,font,filterBadge,resultsX+64,top+44,resultsWidth-64,onlyCraftable?accent:MUTED);
        }
        resultBar.extractRenderState(g);
        if(filtered.isEmpty()){
            String emptyKey=menu.kind().synthesis()&&onlyCraftable
                    ?(stockState==SynthesizerCategory.StockState.SYNCING?"stock_syncing":"no_craftable")
                    :menu.kind().synthesis()&&!showLocked&&selectedCategory==SynthesizerCategory.ALL&&search.getValue().isBlank()?"no_known"
                    :"no_matches";
            ScreenChrome.twoLines(g,font,tr(emptyKey).getString(),resultsX+3,resultsTop+5,resultsWidth-10,MUTED);
        }
        String count=(filtered.size()==1?tr("count_one"):tr("count",filtered.size())).getString();
        ScreenChrome.text(g,font,count,resultsX,top+panelHeight-11,resultsWidth,MUTED);
        drawDetails(g,mouseX,mouseY);
        super.extractRenderState(g,mouseX,mouseY,partialTick);
        if(search.getValue().isEmpty()&&search.isFocused())ScreenChrome.text(g,font,tr("search").getString(),search.getX()+2,search.getY(),search.getWidth()-2,MUTED);
    }
    private void drawDetails(GuiGraphicsExtractor g,int mouseX,int mouseY) {
        var product=focused();
        if(product==null) {
            ScreenChrome.icon(g,UiIcon.HELP,detailX+3,top+24,MUTED);
            ScreenChrome.twoLines(g,font,tr("select_hint").getString(),detailX+21,top+28,detailWidth-26,MUTED);return;
        }
        boolean selected=product.id().equals(menu.snapshot().selectedId());
        var preview=menu.snapshot().preview();boolean effective=selected&&preview.id().equals(product.id());
        long energy=effective?preview.energy():product.energy();int ticks=effective?preview.ticks():product.ticks();
        drawProductIcon(g,product,detailX+4,top+24);
        ScreenChrome.twoLines(g,font,productLabel(product),detailX+24,top+23,detailWidth-28,PAPER);
        if(inside(mouseX,mouseY,detailX,top+20,detailWidth,24)) {
            var tooltip=new ArrayList<Component>(List.of(Component.literal(productLabel(product)),Component.literal(product.id()),perBatch(product),
                    tr("cost",Quantities.energy(Quantities.number(energy)),Quantities.duration(ticks)),tr(effective?"upgraded":"base_values"),
                    tr("materials_hint"),tr("material_scroll_hint")));
            tooltip.addAll(requirements(product));g.setComponentTooltipForNextFrame(font,tooltip,mouseX,mouseY);
        }
        List<MaterialRow> entries=materialRows(product,effective&&preview.complete());materials.setSize(entries.size());
        for(int row=0;row<materials.visibleRows()&&materials.offset()+row<entries.size();row++)
            drawMaterial(g,entries.get(materials.offset()+row),ingredientTop+row*MATERIAL_PITCH,mouseX,mouseY);
        materialBar.extractRenderState(g);
        int costY=footerY-29;
        ScreenChrome.icon(g,UiIcon.ENERGY,detailX+2,costY-4,PAPER);
        g.text(font,Quantities.compact(energy),detailX+18,costY,PAPER,false);
        int timeX=detailX+detailWidth/2;ScreenChrome.icon(g,UiIcon.TIME,timeX-2,costY-4,PAPER);
        ScreenChrome.text(g,font,Quantities.duration(ticks).getString(),timeX+14,costY,detailX+detailWidth-timeX-18,PAPER);
        var requirements=requirements(product);
        Component note=requirements.isEmpty()?perBatch(product):requirements.getFirst();
        if(requirements.isEmpty())ScreenChrome.text(g,font,note.getString(),detailX+4,costY+12,detailWidth-8,MUTED);
        else {
            boolean pressure=note.equals(Component.translatable("gui.rematter.viewer.pressure_required"));
            String key=note.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents tc?tc.getKey():"";
            boolean catalyst=key.equals("gui.rematter.viewer.catalyst_required");
            boolean probe=key.startsWith("status.rematter.requires_probe_");
            ScreenChrome.icon(g,pressure?UiIcon.SLOT_PRESSURE:catalyst?UiIcon.SLOT_LENS:probe?UiIcon.LOCATE:UiIcon.LOCKED,detailX+2,costY+8,probe?accent:UiPalette.WARNING);
            String text=pressure?Component.translatable("item.rematter.pressure_module").getString():note.getString();
            ScreenChrome.text(g,font,text,detailX+20,costY+12,detailWidth-24,probe?PAPER:UiPalette.WARNING);
        }
        if(inside(mouseX,mouseY,detailX,costY,detailWidth,20)) {
            var tooltip=new ArrayList<Component>(List.of(tr("cost",Quantities.energy(Quantities.number(energy)),Quantities.duration(ticks)),perBatch(product)));
            tooltip.addAll(requirements);g.setComponentTooltipForNextFrame(font,tooltip,mouseX,mouseY);
        }
    }
    private void drawMaterial(GuiGraphicsExtractor g,MaterialRow material,int y,int mouseX,int mouseY) {
        int stripe=material.output()?UiPalette.ACCENT:UiPalette.WARNING;
        if(material.header()) {
            g.fill(detailX+3,y+3,detailX+detailWidth-7,y+MATERIAL_PITCH-2,UiPalette.RECESS);
            g.fill(detailX+3,y+3,detailX+5,y+MATERIAL_PITCH-2,stripe);
            ScreenChrome.icon(g,material.output()?UiIcon.SLOT_OUTPUT:UiIcon.SLOT_INPUT,detailX+6,y+2,stripe);
            ScreenChrome.text(g,font,tr(material.output()?"section_produces":"section_consumes").getString(),detailX+24,y+6,detailWidth-34,stripe);
            if(inside(mouseX,mouseY,detailX+3,y,detailWidth-10,MATERIAL_PITCH-1)) {
                g.setComponentTooltipForNextFrame(font,List.of(tr("materials_hint"),tr("material_scroll_hint")),mouseX,mouseY);
            }
            return;
        }
        int color=phaseColor(material.phase());
        g.fill(detailX+3,y,detailX+detailWidth-7,y+MATERIAL_PITCH-1,UiPalette.PANEL);
        g.fill(detailX+3,y,detailX+5,y+MATERIAL_PITCH-1,stripe);
        if(material.physicalOutput()&&focused()!=null)drawProductIcon(g,focused(),detailX+6,y+2);
        else if(material.key()!=null)SubstanceIcon.draw(g,detailX+6,y+2,material.key());
        else ScreenChrome.icon(g,UiIcon.UNKNOWN,detailX+6,y+2,color);
        String name=(material.output()?"+ ":"- ")+material.label();
        ScreenChrome.text(g,font,name,detailX+24,y+1,detailWidth-34,material.known()?PAPER:UiPalette.WARNING);
        if(material.physicalOutput()&&focused()!=null) {
            ScreenChrome.text(g,font,perBatch(focused()).getString(),detailX+24,y+11,detailWidth-34,UiPalette.ACCENT);
            if(inside(mouseX,mouseY,detailX+3,y,detailWidth-10,MATERIAL_PITCH-1)) {
                g.setComponentTooltipForNextFrame(font,List.of(Component.literal(material.label()),perBatch(focused())),mouseX,mouseY);
            }
            return;
        }
        String available=material.available().isPresent()?Quantities.compact(material.available().getAsLong()):"?";
        Component quantities=material.output()?tr("yield",Quantities.compact(material.required())):tr("needed_available",Quantities.compact(material.required()),available);
        int amountColor=material.output()?color:material.available().isEmpty()?MUTED:material.available().getAsLong()>=material.required()?accent:UiPalette.WARNING;
        ScreenChrome.text(g,font,quantities.getString(),detailX+24,y+11,detailWidth-34,amountColor);
        if(inside(mouseX,mouseY,detailX+3,y,detailWidth-10,MATERIAL_PITCH-1)) {
            var tooltip=material.key()==null?new ArrayList<Component>():new ArrayList<>(SubstanceDetails.tooltip(new SubstanceDetails.Hover(material.key(),material.required()),true));
            tooltip.add(tr(material.output()?"produces":"needs",Quantities.matter(Quantities.number(material.required()))));
            if(!material.output())tooltip.add(material.available().isPresent()?tr("available",Quantities.matter(Quantities.number(material.available().getAsLong()))):tr("available_unknown"));
            g.setComponentTooltipForNextFrame(font,tooltip,mouseX,mouseY);
        }
    }
    @Override public java.util.Optional<SubstanceDetails.Hover> substanceAt(double x,double y){
        if(!inside(x,y,detailX+3,ingredientTop,detailWidth-10,materials.visibleRows()*MATERIAL_PITCH))return java.util.Optional.empty();
        var product=focused();if(product==null)return java.util.Optional.empty();
        var preview=menu.snapshot().preview();boolean effective=product.id().equals(menu.snapshot().selectedId())&&preview.id().equals(product.id())&&preview.complete();
        var values=materialRows(product,effective);int index=materials.offset()+(int)((y-ingredientTop)/MATERIAL_PITCH);
        if(index>=values.size())return java.util.Optional.empty();var value=values.get(index);
        return value.key()==null?java.util.Optional.empty():java.util.Optional.of(new SubstanceDetails.Hover(value.key(),value.required()));
    }
    @Override public net.minecraft.client.renderer.Rect2i substancePanelBounds(){return new net.minecraft.client.renderer.Rect2i(left,top,panelWidth,panelHeight);}
    @Override public int substanceAccent(){return accent;}
    private static boolean inside(double mx,double my,int x,int y,int width,int height){return mx>=x&&mx<x+width&&my>=y&&my<y+height;}

    private com.google.gson.JsonObject knownTargetsSource;
    private java.util.Set<String> knownTargetSet = java.util.Set.of();

    private boolean known(ProcessPresentation.Product product){
        var extras = menu.extras();
        if(!menu.kind().synthesis()||extras.has("researchEnabled")&&!extras.get("researchEnabled").getAsBoolean())return true;
        if(extras!=knownTargetsSource){
            knownTargetsSource=extras;
            if(extras.has("knownTargets")&&extras.get("knownTargets").isJsonArray()){
                var built=new java.util.HashSet<String>();
                for(var el:extras.getAsJsonArray("knownTargets"))if(el.isJsonPrimitive())built.add(el.getAsString());
                knownTargetSet=java.util.Set.copyOf(built);
            }else knownTargetSet=java.util.Set.of();
        }
        return knownTargetSet.contains(product.outputId());
    }
    private static Component perBatch(ProcessPresentation.Product product) {
        long count = product.outputCount();
        Component value = switch (product.outputKind()) {
            case "fluid" -> Quantities.fluid(Long.toString(count));
            case "item" -> count == 1 ? tr("one_item") : tr("items", count);
            default -> count == 1 ? tr("one_substance") : tr("substances", count);
        };
        return tr("per_batch", value);
    }
    private List<Component> requirements(ProcessPresentation.Product product) {
        var req=ProcessPresentation.requirements(registry,menu.kind(),product);
        var lines=new ArrayList<Component>();
        if(req.pressure())lines.add(Component.translatable("gui.rematter.viewer.pressure_required"));
        if(!req.catalystItemId().isEmpty())lines.add(Component.translatable("gui.rematter.viewer.catalyst_required",SubstanceNames.catalystRequirement(req.catalystItemId())));
        if(req.minField()>0)lines.add(Component.translatable("gui.rematter.viewer.min_field_required",req.minField()));
        if(!req.probeBelow().isEmpty())lines.add(SubstanceNames.probeRequirement(req.probeBelow()));
        if(!req.advancement().isEmpty())lines.add(Component.translatable("gui.rematter.viewer.advancement_required",req.advancement()));
        return lines;
    }


    /** Rebuilt only when the product, the preview or the synchronized stock changes. */
    private List<MaterialRow> materialRows(ProcessPresentation.Product product, boolean effective) {
        var snapshot = menu.snapshot();
        var stock = menu.stock();
        if (product == rowsProduct && effective == rowsEffective && snapshot == rowsSnapshot && stock == rowsStock) return rows;
        List<MaterialRow> inRows = new ArrayList<>();
        List<MaterialRow> outRows = new ArrayList<>();
        if (effective) {
            var preview = snapshot.preview();
            for (var amount : preview.inputs()) inRows.add(row(amount, snapshot.capacity() > 0 ? OptionalLong.of(amount.available()) : OptionalLong.empty(), false));
            for (var amount : preview.outputs()) outRows.add(row(amount, OptionalLong.empty(), true));
        } else {
            Map<SubstanceKey, Long> available = new HashMap<>();
            for (var entry : stock.entries()) {
                var key = key(entry.id(), entry.phase());
                if (key != null) available.put(key, entry.amount());
            }
            boolean complete = stock.complete() && snapshot.capacity() > 0;
            product.inputs().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> inRows.add(row(entry,
                    ProcessPresentation.available(available, complete, entry.getKey()), false)));
            product.outputs().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> outRows.add(row(entry, OptionalLong.empty(), true)));
        }
        if (outRows.isEmpty() && (product.outputKind().equals("item") || product.outputKind().equals("fluid"))) {
            outRows.add(new MaterialRow(null, product.outputId(), product.name(),
                    product.outputKind().equals("fluid") ? "liquid" : "solid", true, product.outputCount(), OptionalLong.empty(), true, false, true));
        }
        List<MaterialRow> result = new ArrayList<>(inRows.size() + outRows.size() + 2);
        if (!inRows.isEmpty()) {
            result.add(headerRow(false));
            result.addAll(inRows);
        }
        if (!outRows.isEmpty()) {
            result.add(headerRow(true));
            result.addAll(outRows);
        }
        rowsProduct = product;
        rowsEffective = effective;
        rowsSnapshot = snapshot;
        rowsStock = stock;
        rows = List.copyOf(result);
        return rows;
    }

    private static MaterialRow headerRow(boolean output) {
        return new MaterialRow(null, "", "", "solid", true, 0L, OptionalLong.empty(), output, true, false);
    }

    private static MaterialRow row(MachineSnapshot.Amount amount, OptionalLong available, boolean output) {
        String name = SubstanceNames.substance(amount.id(), amount.phase(), amount.known()).getString();
        return new MaterialRow(key(amount.id(), amount.phase()), amount.id(), amount.known() ? SubstanceLabels.shortLabel(amount.id(), name) : name,
                amount.phase(), amount.known(), amount.required(), available, output, false, false);
    }

    private static MaterialRow row(Map.Entry<SubstanceKey, Long> amount, OptionalLong available, boolean output) {
        SubstanceKey key = amount.getKey();
        String name = SubstanceNames.substance(key).getString();
        boolean known = SubstanceNames.known(key);
        return new MaterialRow(key, key.id().toString(), known ? SubstanceLabels.shortLabel(key.id().toString(), name) : name,
                SubstanceNames.phaseId(key.phase()), known, amount.getValue(), available, output, false, false);
    }

    private static SubstanceKey key(String id, String phase) {
        try { return new SubstanceKey(SubstanceId.parse(id), Phase.valueOf(phase.toUpperCase(Locale.ROOT))); }
        catch (IllegalArgumentException invalid) { return null; }
    }

    private record MaterialRow(SubstanceKey key, String id, String label, String phase, boolean known, long required,
                               OptionalLong available, boolean output, boolean header, boolean physicalOutput) {}

    private static String productSymbol(ProcessPresentation.Product product) {
        return product.outputs().size() == 1
                ? SubstanceLabels.iconLabel(product.outputs().keySet().iterator().next().id()) : "";
    }

    private static String productLabel(ProcessPresentation.Product product) {
        return SubstanceLabels.prefixed(productSymbol(product), product.name());
    }

    private static ItemStack item(String id) {
        Identifier key = Identifier.parse(id);
        return BuiltInRegistries.ITEM.containsKey(key) ? new ItemStack(BuiltInRegistries.ITEM.getValue(key)) : ItemStack.EMPTY;
    }
    private static ItemStack fluidIcon(String id) {
        Identifier key = Identifier.parse(id);
        if (!BuiltInRegistries.FLUID.containsKey(key)) return ItemStack.EMPTY;
        var bucket = BuiltInRegistries.FLUID.getValue(key).getBucket();
        return new ItemStack(bucket == Items.AIR ? Items.BUCKET : bucket);
    }
    private void drawProductIcon(GuiGraphicsExtractor graphics, ProcessPresentation.Product product, int x, int y) {
        ItemStack icon = icons.computeIfAbsent(product.id(), ignored -> {
            if (product.outputKind().equals("item")) return item(product.outputId());
            if (product.outputKind().equals("fluid")) return fluidIcon(product.outputId());
            return ItemStack.EMPTY;
        });
        if (!icon.isEmpty()) graphics.item(icon, x, y);
        else {
            var key = product.outputs().keySet().stream().sorted().findFirst().orElse(null);
            if(key!=null) SubstanceIcon.draw(graphics,x,y,key);
            else ScreenChrome.icon(graphics,UiIcon.UNKNOWN,x,y,accent);
        }
    }

    private static int phaseColor(String phase) {
        return switch (phase) { case "gas" -> UiPalette.GAS; case "liquid" -> UiPalette.LIQUID; default -> UiPalette.WARNING; };
    }


    private final class ProductButton extends DarkButton {
        private ProcessPresentation.Product product;
        private String label="";
        ProductButton(Button.Builder builder){super(builder,null,false);}
        void setProduct(ProcessPresentation.Product value) {
            if(product==value)return;product=value;
            if(value==null)return;
            label=productLabel(value);setMessage(Component.literal(label));
            var hint=Component.literal(label+"\n"+value.id()+"\n").append(perBatch(value)).append("\n").append(tr("view_hint"));
            if(menu.kind().synthesis()&&!known(value))hint.append("\n").append(tr("locked_hint"));
            requirements(value).forEach(line->hint.append("\n").append(line));setTooltip(Tooltip.create(hint));
        }
        @Override protected void extractContents(GuiGraphicsExtractor g,int mouseX,int mouseY,float partialTick) {
            if(product==null)return;
            ScreenChrome.raised(g,getX(),getY(),getWidth(),getHeight(),product.id().equals(focusedId)||isHoveredOrFocused(),active);
            drawProductIcon(g,product,getX()+1,getY()+1);
            boolean unlocked=known(product);
            if(!unlocked)ScreenChrome.icon(g,UiIcon.LOCKED,getX(),getY()+1,UiPalette.DISABLED);
            boolean chosen=product.id().equals(menu.snapshot().selectedId());
            if(chosen)g.fill(getX()+getWidth()-3,getY()+3,getX()+getWidth()-1,getY()+getHeight()-3,accent);
            ScreenChrome.text(g,font,label,getX()+20,getY()+5,getWidth()-23,unlocked?PAPER:UiPalette.DISABLED);
        }
    }
}
