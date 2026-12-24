package dev.devpanda.factorynetwork.client;

import dev.devpanda.factorynetwork.util.Texts;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.devpanda.bamboocef.web.api.WebSurface;
import dev.devpanda.factorynetwork.client.menu.TerminalMenu;
import dev.devpanda.factorynetwork.lang.Diagnostic;
import dev.devpanda.factorynetwork.lang.Project;
import dev.devpanda.factorynetwork.network.packet.DeployProgramPacket;
import dev.devpanda.factorynetwork.terminal.TerminalTab;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;

/** One web editor, bound to the same open menu that authorizes the native editor. */
final class EditorSession {
    private static final Gson JSON = new Gson();
    private final Minecraft client;
    private final Screen parent;
    private final Screen screen;
    private final TerminalMenu menu;
    private final BlockPos terminal;
    private final WebSurface surface;
    private long revision;
    private int ticks;
    private boolean ready;
    private boolean deployPending;
    private boolean closed;
    private String lastState = "";
    private Project checkedProject;
    private long checkedNetwork = -1;
    private java.util.List<Diagnostic> problems = java.util.List.of();

    EditorSession(Minecraft client, Screen parent, TerminalMenu menu, WebSurface surface) {
        this.client = client;
        this.parent = parent;
        this.screen = client.screen;
        this.menu = menu;
        this.terminal = menu.position();
        this.surface = surface;
        surface.onMessage(this::receive);
    }

    private boolean connected() {
        return client.level != null && client.player != null
                && client.player.containerMenu == menu && menu.allows(TerminalTab.CODE);
    }

    private void receive(String message) {
        if (closed || !surface.alive() || !connected()) return;
        try {
            if (message.length() > 2 * 1024 * 1024) {
                throw new IllegalArgumentException(Texts.of("msg.factorynetwork.editor_session.editor_message_too_large"));
            }
            JsonObject request = JsonParser.parseString(message).getAsJsonObject();
            String type = request.get("type").getAsString();
            switch (type) {
                case "ready" -> { ready = true; publish(true); }
                case "change" -> {
                    long incoming = request.get("revision").getAsLong();
                    if (incoming <= revision) return;
                    // Echo rejected revisions too, so the page can restore the authoritative draft.
                    revision = incoming;
                    Project next = EditorProtocol.readProject(request.getAsJsonObject("files"),
                            ClientProjectState.draft(), ClientProjectState.locks());
                    ClientProjectState.setDraft(next);
                    ClientDeployState.clear();
                    deployPending = false;
                    ticks = 0;
                }
                case "check" -> publish(true);
                case "save" -> { ClientProjectState.flush(); publish(true); }
                case "deploy" -> {
                    if (deployPending) return;
                    var parsed = ClientProjectState.draft().parse(ClientNetworkView.INSTANCE);
                    if (parsed.hasErrors()) {
                        throw new IllegalArgumentException(Texts.of("msg.factorynetwork.editor_session.please_fix_compiler_errors_before_applying"));
                    }
                    ClientProjectState.flush();
                    ClientDeployState.clear();
                    deployPending = true;
                    ClientPacketDistributor.sendToServer(DeployProgramPacket.of(terminal, ClientProjectState.draft()));
                    publish(true);
                }
                case "close" -> close(true);
                // Ctrl+click on a word of the language: its page in the manual.
                // The web editor's hover: the value of a reading expression.
                case "evaluate" -> {
                    String expression = request.get("expression").getAsString();
                    long id = request.get("id").getAsLong();
                    dev.devpanda.factorynetwork.client.LiveValues.ask(expression, value -> {
                        JsonObject answer = new JsonObject();
                        answer.addProperty("type", "value");
                        answer.addProperty("id", id);
                        answer.addProperty("value", value);
                        surface.postMessage(JSON.toJson(answer));
                    });
                }
                case "guide" -> {
                    String word = request.get("word").getAsString();
                    net.minecraft.client.Minecraft.getInstance().execute(() ->
                            dev.devpanda.factorynetwork.client.ManualTopics.open(word));
                }
                default -> throw new IllegalArgumentException(Texts.of("msg.factorynetwork.editor_session.unknown_editor_action"));
            }
        } catch (RuntimeException invalid) {
            JsonObject error = new JsonObject();
            error.addProperty("type", "error");
            error.addProperty("revision", revision);
            error.addProperty("message", invalid.getMessage() == null ? Texts.of("msg.factorynetwork.editor_session.invalid_editor_message") : invalid.getMessage());
            surface.postMessage(JSON.toJson(error));
            publish(true);
        }
    }

    boolean tick() {
        if (closed) return false;
        if (!connected()) {
            publish(true);
            close(false);
            if (client.screen == screen) client.setScreen(null);
            return false;
        }
        if (!surface.alive() || client.screen != screen) {
            close(client.screen == null);
            return false;
        }
        if (ClientDeployState.hasMessage()) deployPending = false;
        if (++ticks >= 5) {
            ticks = 0;
            publish(false);
        }
        return true;
    }

    private void publish(boolean force) {
        if (!ready || closed || !surface.alive()) return;
        Project draft = ClientProjectState.draft();
        JsonObject state = new JsonObject();
        state.addProperty("type", "state");
        state.addProperty("revision", revision);
        state.addProperty("connected", connected());
        state.add("files", JSON.toJsonTree(draft.files()));
        state.add("locks", JSON.toJsonTree(ClientProjectState.locks()));
        state.addProperty("dirty", ClientProjectState.isDirty());
        state.addProperty("awaitingSave", ClientProjectState.awaitingSave());
        state.addProperty("saveError", ClientProjectState.saveError());
        state.addProperty("deployed", ClientProjectState.isDeployed());
        state.addProperty("deployPending", deployPending);
        JsonObject deploy = new JsonObject();
        deploy.addProperty("accepted", ClientDeployState.wasAccepted());
        deploy.addProperty("message", ClientDeployState.message());
        state.add("deploy", deploy);
        state.add("connectors", JSON.toJsonTree(ClientNetworkState.connectors()));
        state.add("displays", JSON.toJsonTree(ClientNetworkState.displays()));
        state.add("workers", JSON.toJsonTree(ClientNetworkState.workers()));
        state.addProperty("status", !ClientProjectState.saveError().isEmpty() ? ClientProjectState.saveError()
                : ClientProjectState.awaitingSave() ? Texts.of("msg.factorynetwork.editor_session.waiting_for_save_confirmation")
                : ClientProjectState.isDirty() ? Texts.of("msg.factorynetwork.editor_session.saving_draft")
                : ClientProjectState.isDeployed() ? Texts.of("msg.factorynetwork.editor_session.this_version_running_network") : Texts.of("msg.factorynetwork.editor_session.draft_saved_not_applied_yet"));
        JsonArray diagnostics = new JsonArray();
        if (!draft.equals(checkedProject) || checkedNetwork != ClientNetworkState.revision()) {
            problems = draft.parse(ClientNetworkView.INSTANCE).diagnostics();
            checkedProject = draft;
            checkedNetwork = ClientNetworkState.revision();
        }
        for (Diagnostic diagnostic : problems) {
            JsonObject item = new JsonObject();
            item.addProperty("file", diagnostic.file());
            item.addProperty("start", diagnostic.span().start());
            item.addProperty("end", diagnostic.span().end());
            item.addProperty("line", diagnostic.span().line());
            item.addProperty("column", diagnostic.span().column());
            item.addProperty("severity", diagnostic.isError() ? "error" : "warning");
            item.addProperty("message", Texts.show(diagnostic.message()));
            item.addProperty("hint", Texts.show(diagnostic.hint()));
            diagnostics.add(item);
        }
        state.add("diagnostics", diagnostics);
        String encoded = JSON.toJson(state);
        if (force || !encoded.equals(lastState)) {
            surface.postMessage(encoded);
            lastState = encoded;
        }
    }

    void close(boolean restoreParent) {
        if (closed) return;
        boolean canRestore = connected();
        if (canRestore) ClientProjectState.flush();
        closed = true;
        surface.onMessage(null);
        surface.close();
        if (restoreParent && canRestore) client.setScreen(parent);
    }
}
