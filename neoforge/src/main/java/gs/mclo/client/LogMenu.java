package gs.mclo.client;

import gs.mclo.Constants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.*;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;

import java.nio.file.Path;
import java.util.concurrent.*;

@EventBusSubscriber(modid = Constants.MOD_ID, value = Dist.CLIENT)
public final class LogMenu {
    private static boolean busy;

    private static Component label(String key, Object... args) {
        return Component.translatable("mclogs.maicraft." + key, args);
    }

    @SubscribeEvent
    public static void init(ScreenEvent.Init.Post event) {
        Screen screen = event.getScreen();
        if (!(screen instanceof TitleScreen || screen instanceof PauseScreen)) return;
        var widgets = event.getListenersList().stream()
                .filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast)
                .filter(w -> w.visible).toList();
        var rows = widgets.stream().filter(w -> w.getWidth() >= 95 && w.getX() < screen.width / 2)
                .sorted(java.util.Comparator.comparingInt(AbstractWidget::getY)).toList();
        for (var row : rows) {
            int y = row.getY();
            for (int x = row.getX() - 24; x >= 2; x -= 24) {
                int left = x;
                if (widgets.stream().anyMatch(w -> left < w.getX() + w.getWidth() && left + 20 > w.getX()
                        && y < w.getY() + w.getHeight() && y + 20 > w.getY())) continue;
                event.addListener(Button.builder(Component.literal("↑"), button ->
                        request(Minecraft.getInstance().gameDirectory.toPath().resolve("logs/latest.log")))
                        .bounds(x, y, 20, 20).tooltip(Tooltip.create(label("upload")))
                        .createNarration(message -> label("upload").copy()).build());
                return;
            }
        }
    }

    public static void request(Path file) {
        Minecraft mc = Minecraft.getInstance();
        mc.tell(() -> {
            if (busy) return;
            Screen parent = mc.screen;
            mc.setScreen(new ConfirmScreen(ok -> {
                if (!ok) {
                    mc.setScreen(parent);
                    return;
                }
                busy = true;
                Status progress = new Status(parent, label("sending"), null);
                mc.setScreen(progress);
                LogUpload.upload(file, progress::askBackup).whenCompleteAsync((url, error) -> {
                    busy = false;
                    if (mc.screen != progress) return;
                    if (error != null && error.getCause() instanceof CancellationException) {
                        mc.setScreen(parent);
                    } else {
                        mc.setScreen(new Status(parent, label(error == null ? "done" : "failed"), url));
                    }
                }, mc);
            }, label("upload"), label("confirm", file.getFileName().toString())));
        });
    }

    private static final class Status extends Screen {
        private final Screen parent;
        private final String url;

        Status(Screen parent, Component title, String url) {
            super(title);
            this.parent = parent;
            this.url = url;
        }

        CompletableFuture<Boolean> askBackup() {
            var choice = new CompletableFuture<Boolean>();
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                if (mc.screen != this) {
                    choice.complete(false);
                    return;
                }
                var answered = new java.util.concurrent.atomic.AtomicBoolean();
                mc.setScreen(new ConfirmScreen(yes -> {
                    answered.set(true);
                    mc.setScreen(this);
                    choice.complete(yes);
                }, label("backup"), label("warning")) {
                    @Override public void removed() {
                        if (!answered.get()) choice.complete(false);
                    }
                });
            });
            return choice;
        }

        @Override protected void init() {
            if (busy) return;
            if (url != null) {
                addRenderableWidget(Button.builder(label("copy"), button -> {
                    minecraft.keyboardHandler.setClipboard(url);
                    button.setMessage(label("copied"));
                }).bounds(width / 2 - 100, height / 2 + 8, 200, 20).build());
            }
            addRenderableWidget(Button.builder(Component.translatable("gui.back"), button -> onClose())
                    .bounds(width / 2 - 100, height / 2 + 32, 200, 20).build());
        }

        @Override public boolean shouldCloseOnEsc() { return !busy; }
        @Override public void onClose() { minecraft.setScreen(parent); }

        @Override public void render(GuiGraphics g, int x, int y, float tick) {
            super.render(g, x, y, tick);
            g.drawCenteredString(font, title, width / 2, height / 2 - 40, 0xffffff);
            if (url != null) g.drawCenteredString(font, url, width / 2, height / 2 - 16, 0x80eaff);
        }
    }
}
