package org.realisticworldgen.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.realisticworldgen.fabric.KilnMenu;
import org.realisticworldgen.fabric.WoodcutterMenu;

final class WorkshopScreens {
    private WorkshopScreens() {}

    static final class Kiln extends AbstractContainerScreen<KilnMenu> {
        private static final Identifier BASE=Identifier.withDefaultNamespace("textures/gui/container/furnace.png");
        private static final Identifier FIRE=Identifier.withDefaultNamespace("container/furnace/lit_progress");
        private static final Identifier ARROW=Identifier.withDefaultNamespace("container/furnace/burn_progress");

        Kiln(KilnMenu menu,Inventory inventory,Component title) {super(menu,inventory,title,176,166);}
        @Override public void extractBackground(GuiGraphicsExtractor g) {
            super.extractBackground(g);
            g.blit(GuiPipeline.TEXTURED,BASE,leftPos,topPos,0,0,176,166,256,256);
            int flame=menu.pixels(0,14),progress=menu.pixels(2,24);
            if(flame>0)g.blitSprite(GuiPipeline.TEXTURED,FIRE,14,14,0,14-flame,leftPos+56,topPos+50-flame,14,flame);
            if(progress>0)g.blitSprite(GuiPipeline.TEXTURED,ARROW,24,16,0,0,leftPos+79,topPos+34,progress,16);
        }
    }

    static final class Cutter extends AbstractContainerScreen<WoodcutterMenu> {
        private static final Identifier BASE=Identifier.withDefaultNamespace("textures/gui/container/stonecutter.png");
        private final CutButton[] buttons=new CutButton[6];
        private ItemStack shown=ItemStack.EMPTY;
        Cutter(WoodcutterMenu menu,Inventory inventory,Component title) {super(menu,inventory,title,176,166);}
        @Override protected void init() {
            super.init();
            for(int i=0;i<buttons.length;i++)buttons[i]=addRenderableWidget(new CutButton(i));
            refresh();
        }

        private void refresh() {
            shown=menu.getSlot(0).getItem().copy();
            for(var button:buttons)button.show(menu.preview(button.shape));
        }

        @Override protected void containerTick() {
            super.containerTick();
            if(!ItemStack.isSameItemSameComponents(shown,menu.getSlot(0).getItem()))refresh();
        }

        private void select(int shape) {
            if(minecraft.gameMode!=null&&menu.clickMenuButton(minecraft.player,shape))
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId,shape);
        }

        private final class CutButton extends Button {
            private final int shape;
            private ItemStack stack=ItemStack.EMPTY;
            CutButton(int shape) {
                super(leftPos+50+26*(shape%3),topPos+16+25*(shape/3),25,24,
                        Component.empty(),b->select(shape),DEFAULT_NARRATION);
                this.shape=shape;
                setTabOrderGroup(BETWEEN_INPUT_OUTPUT_TAB_GROUP);
            }
            void show(ItemStack stack) {
                this.stack=stack;
                active=visible=!stack.isEmpty();
                if(visible) {
                    var text=Component.literal(stack.getCount()+" × ").append(stack.getHoverName());
                    setMessage(text);
                    setTooltip(Tooltip.create(text));
                }
            }
            @Override protected void extractContents(GuiGraphicsExtractor g) {
                int x=getX(),y=getY();
                boolean selected=menu.selected()==shape;
                g.fill(x,y,x+25,y+24,selected?0xff67503a:0xffebe2c9);
                g.fill(x+1,y+1,x+25,y+24,selected?0xfff2d294:0xff726253);
                g.fill(x+1,y+1,x+24,y+23,selected?0xffae8152:0xffb6a68c);
                if(isHighlighted())g.outline(x,y,25,24,0xffffffff);
                g.item(stack,x+4,y+4);
            }
        }

        @Override public void extractBackground(GuiGraphicsExtractor g) {
            super.extractBackground(g);
            g.blit(GuiPipeline.TEXTURED,BASE,leftPos,topPos,0,0,176,166,256,256);
            g.fill(leftPos+48,topPos+14,leftPos+132,topPos+70,0xffc6c6c6);
            g.fill(leftPos+49,topPos+15,leftPos+128,topPos+66,0xff51483c);
            if(shown.isEmpty())g.item(new ItemStack(net.minecraft.world.item.Items.OAK_LOG),leftPos+80,topPos+32);
        }
    }
}
