package org.ja4.trainmod;

import com.electronwill.nightconfig.core.io.ParsingException;
import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.mojang.logging.LogUtils;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.BindException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

final class CtcWebServer implements AutoCloseable {
    private static final Logger LOG = LogUtils.getLogger();
    private static final Gson JSON = new Gson();
    private static final String CSP = "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; "
        + "img-src 'self'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'";
    private static final int POLL_CACHE_TICKS = 10;
    private static final int MAX_REQUEST = 2048;
    private static volatile @Nullable CtcWebServer active;

    record Binding(InetAddress address, int prefix) {
        boolean allows(InetAddress peer) {
            if (address.isLoopbackAddress()) return peer.isLoopbackAddress();
            if (peer.isLoopbackAddress()) return true;
            if (!(peer instanceof Inet4Address) || !CtcWebConfig.isLocalAddress(peer) || prefix <= 0 || prefix > 32) return false;
            byte[] local = address.getAddress(), remote = peer.getAddress();
            for (int i = 0, remaining = prefix; remaining > 0; i++, remaining -= 8) {
                int mask = 0xff << (8 - Math.min(8, remaining)) & 0xff;
                if (((local[i] ^ remote[i]) & mask) != 0) return false;
            }
            return true;
        }
    }

    private record Reply(int status, String contentType, byte[] body) {}
    private record ErrorBody(String message) {}
    private record Request(UUID tower, String action, @Nullable UUID device, @Nullable String position,
                           CtcInterlock.@Nullable Selection from, CtcInterlock.@Nullable Selection to) {}
    private record CommandResult(String message, boolean accepted) {}
    private record State(String role, List<CtcWebPanel.Tower> towers, CtcWebPanel.@Nullable Panel panel) {}
    private record TowerSite(ServerLevel level, TrafficControl control, TrafficControl.Tower tower) {}
    private record Sample(int tick, TrafficBoardSurvey survey, CtcWebPanel.Panel panel) {}
    private record RouteSelection(UUID tower, CtcInterlock.Selection from, CtcInterlock.Selection to) {}
    private record RouteSurvey(long requestedAt, TrafficBoardSurvey.RouteSurvey survey) {}

    private final MinecraftServer server;
    private final CtcWebConfig config;
    private final int port;
    private final List<HttpServer> listeners = new ArrayList<>();
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(1, 4, 20, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(16), Thread.ofPlatform().daemon().name("Trainmod CTC HTTP-", 0).factory(),
        new ThreadPoolExecutor.CallerRunsPolicy());
    private final Map<UUID, Sample> samples = new HashMap<>();
    private final Map<RouteSelection, RouteSurvey> routeSurveys = new HashMap<>();
    private final Map<String, Reply> assets;
    private volatile boolean closed;

    static void started(ServerStartedEvent event) {
        var server = event.getServer();
        if (!ServerConfig.ctcWebEnabled() || !server.isDedicatedServer() && !server.isSingleplayer()) return;
        var file = FMLPaths.CONFIGDIR.get().resolve(CtcWebConfig.FILE_NAME);
        try {
            var config = Boolean.getBoolean("trainmod.ctcWebTest") ? CtcWebConfig.RANDOM_LOCAL
                : CtcWebConfig.read(file, ServerConfig.initialCtcWebPort());
            var web = new CtcWebServer(server, config);
            active = web;
            LOG.info("CTC dispatcher listening on http://{}:{}/", config.loopback().getHostAddress(), web.port());
            web.listenLan();
        } catch (IOException | IllegalArgumentException | ParsingException ex) {
            LOG.warn("Could not start the CTC dispatcher using {}", file, ex);
        }
    }

    static int listeningPort(MinecraftServer server) {
        var web = active;
        return web != null && web.server == server ? web.port() : 0;
    }

    static void stopping(ServerStoppingEvent event) { stop(event.getServer()); }

    static void stopped(ServerStoppedEvent event) { stop(event.getServer()); }

    private static void stop(MinecraftServer server) {
        var web = active;
        if (web == null || web.server != server) return;
        active = null;
        web.close();
    }

    private synchronized void listenLan() {
        if (closed) return;
        try {
            for (Binding binding : localBindings()) {
                try {
                    listen(binding, port);
                    LOG.info("CTC dispatcher listening on http://{}:{}/", binding.address().getHostAddress(), port);
                } catch (IOException ex) {
                    LOG.warn("Could not open CTC dispatcher on {}:{}", binding.address().getHostAddress(), port, ex);
                }
            }
        } catch (IOException ex) {
            LOG.warn("Could not enumerate interfaces for the LAN CTC dispatcher", ex);
        }
    }

    private List<Binding> localBindings() throws IOException {
        var bindings = new ArrayList<Binding>();
        if (config.port() == 0 || config.loopback().equals(config.address())) return bindings;
        var interfaces = NetworkInterface.getNetworkInterfaces();
        while (interfaces.hasMoreElements()) {
            var network = interfaces.nextElement();
            if (!network.isUp()) continue;
            for (var entry : network.getInterfaceAddresses()) {
                var address = entry.getAddress();
                if (address instanceof Inet4Address && !address.isLoopbackAddress()
                    && CtcWebConfig.isLocalAddress(address) && config.allowsLan(address)) {
                    bindings.add(new Binding(address, entry.getNetworkPrefixLength()));
                }
            }
        }
        return bindings.stream().distinct().toList();
    }

    CtcWebServer(MinecraftServer server, CtcWebConfig config) throws IOException {
        this.server = server;
        this.config = config;
        assets = Map.of("/", asset("index.html", "text/html"), "/ctc.css", asset("ctc.css", "text/css"),
            "/ctc.js", asset("ctc.js", "text/javascript"));
        try {
            port = listenLocal();
        } catch (IOException | RuntimeException ex) {
            close();
            throw ex;
        }
    }

    private int listenLocal() throws IOException {
        var binding = new Binding(config.loopback(), 8);
        if (config.port() != 0) {
            listen(binding, config.port());
            return config.port();
        }
        for (int attempt = 0; attempt < 32; attempt++) {
            int candidate = ThreadLocalRandom.current().nextInt(10_000, 65_536);
            try {
                listen(binding, candidate);
                return candidate;
            } catch (BindException ignored) {
                // A different local service already holds this port.
            }
        }
        throw new BindException("Could not find a free five-digit CTC port on localhost");
    }

    private void listen(Binding binding, int port) throws IOException {
        var listener = HttpServer.create(new InetSocketAddress(binding.address(), port), 16);
        listeners.add(listener);
        listener.setExecutor(workers);
        listener.createContext("/", exchange -> handle(exchange, binding));
        listener.start();
    }

    int port() { return port; }

    private static Reply asset(String name, String contentType) throws IOException {
        try (var input = CtcWebServer.class.getResourceAsStream("/assets/trainmod/ctc/" + name)) {
            if (input == null) throw new IOException("Missing CTC panel resource " + name);
            return new Reply(200, contentType + "; charset=utf-8", input.readAllBytes());
        }
    }

    private void handle(HttpExchange exchange, Binding binding) throws IOException {
        try (exchange) {
            Reply reply;
            try {
                reply = !closed && allowed(exchange, binding) ? route(exchange)
                    : error(403, "This panel is available on the host or its local LAN.");
            } catch (IllegalArgumentException | JsonParseException ex) {
                reply = error(400, "Invalid CTC request.");
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                reply = error(503, "Minecraft is shutting down.");
            } catch (TimeoutException ex) {
                reply = error(503, "Minecraft is busy. The panel will retry.");
            } catch (ExecutionException | RuntimeException ex) {
                LOG.warn("CTC request failed", ex);
                reply = error(500, "Minecraft could not complete the CTC request.");
            }
            var headers = exchange.getResponseHeaders();
            headers.set("Content-Type", reply.contentType());
            headers.set("Cache-Control", "no-store");
            headers.set("Content-Security-Policy", CSP);
            headers.set("X-Content-Type-Options", "nosniff");
            headers.set("Referrer-Policy", "no-referrer");
            exchange.sendResponseHeaders(reply.status(), reply.body().length);
            exchange.getResponseBody().write(reply.body());
        }
    }

    private static boolean allowed(HttpExchange exchange, Binding binding) {
        if (!binding.allows(exchange.getRemoteAddress().getAddress())) return false;
        var headers = exchange.getRequestHeaders();
        var hosts = headers.get("Host");
        if (hosts == null || hosts.size() != 1 || headers.containsKey("Forwarded")
            || headers.containsKey("X-Forwarded-For") || headers.containsKey("X-Forwarded-Host")) return false;
        String host = hosts.getFirst();
        int port = exchange.getLocalAddress().getPort();
        String portSuffix = port == 80 ? "" : ":" + port;
        String local = exchange.getLocalAddress().getAddress().getHostAddress();
        if (!host.equalsIgnoreCase(local + portSuffix)
            && !(binding.address().isLoopbackAddress() && host.equalsIgnoreCase("localhost" + portSuffix))
            && !(port == 80 && (host.equalsIgnoreCase(local + ":80")
                || binding.address().isLoopbackAddress() && host.equalsIgnoreCase("localhost:80")))) return false;
        String origin = headers.getFirst("Origin");
        return (origin == null || origin.equalsIgnoreCase("http://" + host))
            && !"cross-site".equalsIgnoreCase(headers.getFirst("Sec-Fetch-Site"));
    }

    private Reply route(HttpExchange exchange) throws IOException, InterruptedException, ExecutionException, TimeoutException {
        String path = exchange.getRequestURI().getRawPath();
        String method = exchange.getRequestMethod();
        var file = assets.get(path);
        if (file != null) return method.equals("GET") ? file : error(405, "Use GET for the panel.");
        if (path.equals("/api/state")) {
            if (!method.equals("GET")) return error(405, "Use GET for panel state.");
            String query = exchange.getRequestURI().getRawQuery();
            if (query != null && !query.startsWith("tower=")) return error(400, "Invalid tower selection.");
            UUID selected = query == null ? null : UUID.fromString(query.substring(6));
            return onServer(() -> json(200, state(selected)));
        }
        if (!path.equals("/api/command")) return error(404, "This CTC endpoint does not exist.");
        if (!method.equals("POST")) return error(405, "Use POST for dispatch commands.");
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null || !contentType.split(";", 2)[0].strip().equalsIgnoreCase("application/json")) {
            return error(415, "Send dispatch commands as JSON.");
        }
        byte[] body = exchange.getRequestBody().readNBytes(MAX_REQUEST + 1);
        if (body.length > MAX_REQUEST) return error(413, "The dispatch command is too large.");
        var request = JSON.fromJson(new String(body, StandardCharsets.UTF_8), Request.class);
        if (request == null || request.tower() == null || request.action() == null) {
            return error(400, "A dispatch command needs a tower and action.");
        }
        return onServer(() -> command(request));
    }

    private Reply onServer(Supplier<Reply> work) throws InterruptedException, ExecutionException, TimeoutException {
        if (closed) return error(503, "Minecraft is shutting down.");
        var pending = new CompletableFuture<Reply>();
        server.execute(() -> {
            if (pending.isDone()) return;
            if (closed) {
                pending.complete(error(503, "Minecraft is shutting down."));
                return;
            }
            try {
                pending.complete(work.get());
            } catch (RuntimeException ex) {
                pending.completeExceptionally(ex);
            }
        });
        try {
            return pending.get(4, TimeUnit.SECONDS);
        } finally {
            pending.cancel(false);
        }
    }

    private State state(@Nullable UUID selected) {
        var sites = new ArrayList<TowerSite>();
        for (var level : server.getAllLevels()) {
            var control = TrafficControl.get(level);
            for (var tower : control.towers()) sites.add(new TowerSite(level, control, tower));
        }
        sites.sort(Comparator.comparing((TowerSite site) -> site.tower().name(), String.CASE_INSENSITIVE_ORDER)
            .thenComparing(site -> site.level().dimension().identifier().toString()).thenComparing(site -> site.tower().id()));
        var list = sites.stream().map(site -> new CtcWebPanel.Tower(site.level(), site.tower())).toList();
        if (sites.isEmpty()) return new State("admin", list, null);
        var site = sites.stream().filter(candidate -> candidate.tower().id().equals(selected)).findFirst().orElse(sites.getFirst());
        return new State("admin", list, panel(site, true));
    }

    private CtcWebPanel.Panel panel(TowerSite site, boolean surveyTrack) {
        int tick = server.getTickCount();
        samples.values().removeIf(sample -> tick - sample.tick() > 80);
        UUID id = site.tower().id();
        var previous = samples.get(id);
        if (previous != null && tick - previous.tick() < POLL_CACHE_TICKS
            && previous.panel().tower().equals(new CtcWebPanel.Tower(site.level(), site.tower()))) return previous.panel();
        var survey = previous == null ? new TrafficBoardSurvey(site.level()) : previous.survey();
        var snapshot = site.control().snapshot(site.level(), site.tower());
        boolean surveying = surveyTrack && !snapshot.surveyed() && survey.refresh(site.control().devices(id), snapshot.missingChunks());
        var panel = CtcWebPanel.build(site.level(), site.control(), snapshot, surveying);
        samples.put(id, new Sample(tick, survey, panel));
        return panel;
    }

    private @Nullable TowerSite find(UUID id) {
        for (var level : server.getAllLevels()) {
            var control = TrafficControl.get(level);
            var tower = control.tower(id);
            if (tower != null) return new TowerSite(level, control, tower);
        }
        return null;
    }

    private Reply command(Request request) {
        var site = find(request.tower());
        if (site == null) return error(404, "That tower is no longer available.");
        var control = site.control();
        var tower = site.tower();
        if (request.action().equals("all_stop") || request.action().equals("resume")) {
            boolean hold = request.action().equals("all_stop");
            control.allStop(tower, hold);
            invalidate(tower.id());
            return ok(hold ? "All signals in this tower are at Stop." : "Tower dispatch resumed.");
        }
        if (request.action().equals("mode")) {
            boolean manual = "manual".equals(request.position());
            if (!manual && !"automatic".equals(request.position())) return error(400, "Choose Automatic or Manual.");
            if (manual != tower.manual()) control.changeMode(tower);
            invalidate(tower.id());
            return ok(manual ? "Manual dispatch selected." : "Automatic dispatch selected.");
        }
        if (request.action().equals("cancel_interlock")) {
            if (request.position() == null || !control.cancelInterlock(tower, request.position()))
                return error(404, "That interlock is no longer active in this tower.");
            invalidate(tower.id());
            return ok("Interlock cancelled. Its signals are at Stop.");
        }
        if (request.action().equals("cancel_all_interlocks")) {
            Boolean manual = "manual".equals(request.position()) ? Boolean.TRUE
                : "automatic".equals(request.position()) ? Boolean.FALSE : null;
            int count = control.cancelAllInterlocks(site.level(), tower, manual);
            invalidate(tower.id());
            String item = Boolean.FALSE.equals(manual) ? "reservation" : "interlock";
            return ok(count == 0 ? "No active " + item + "s in this tower."
                : count + " " + item + (count == 1 ? " cancelled. Its signals are at Stop." : "s cancelled. Their signals are at Stop."));
        }
        if (request.action().equals("resume_routing")) {
            control.resumeCancelled(tower);
            invalidate(tower.id());
            return ok("Automatic interlock requests resumed.");
        }
        if (request.action().equals("interlock") || request.action().equals("plan_interlock") || request.action().equals("waive_interlock")) {
            if (!tower.manual() || tower.allStop()) return error(409, "Select Manual and resume the tower before lining a route.");
            if (request.from() == null || request.to() == null || request.to().train() != null)
                return error(400, "Select a starting train or section and a destination section.");
            boolean plan = request.action().equals("plan_interlock");
            long now = System.nanoTime();
            routeSurveys.values().removeIf(waiting -> now - waiting.requestedAt() > TimeUnit.MINUTES.toNanos(1));
            var selection = new RouteSelection(tower.id(), request.from(), request.to());
            var previous = routeSurveys.remove(selection);
            var survey = previous == null ? new TrafficBoardSurvey.RouteSurvey() : previous.survey();
            var result = CtcInterlock.line(site.level(), control, tower, request.from(), request.to(), !plan,
                request.action().equals("waive_interlock"), survey);
            if (result.loading() || plan && result.accepted()) routeSurveys.put(selection, new RouteSurvey(now, survey));
            invalidate(tower.id());
            return json(result.loading() ? 202 : result.accepted() ? 200 : 409, result);
        }
        boolean signal = request.action().equals("signal");
        if (!signal && !request.action().equals("switch")) return error(400, "Unknown dispatch command.");
        if (!tower.manual()) return error(409, "Set the tower to Manual to move its levers.");
        var devices = control.devices(tower.id());
        var device = devices.stream().filter(candidate -> candidate.id().equals(request.device()) && candidate.signal() == signal).findFirst();
        if (device.isEmpty()) return error(404, "That device is not paired to this tower.");
        var target = device.get();
        if (signal) {
            boolean clear = "clear".equals(request.position());
            if (!clear && !"stop".equals(request.position())) return error(400, "Choose Clear or Stop.");
            if (clear && tower.allStop()) return error(409, "Resume the tower before clearing a signal.");
            if (clear && control.detectorHolding(target.pos())) return error(409, "Reset the trackside defect detector before clearing this signal.");
            if (clear && control.signalInterlocked(target.pos())) return error(409, "Cancel the active interlock before clearing this signal.");
            if (clear && !CtcWebPanel.operable(site.level(), target)) return error(409, "That signal or its track is unavailable.");
            UUID opposite = panel(site, false).signalLevers().stream().map(lever -> lever.opposite(target.id()))
                .filter(java.util.Objects::nonNull).findFirst().orElse(null);
            for (var other : devices) {
                if (other.signal() && other.id().equals(opposite) && control.manualSignalRequested(other)) {
                    if (clear && control.signalInterlocked(other.pos())) return error(409, "The opposite signal is interlocked.");
                    control.setManualSignal(site.level(), tower, other, false);
                }
            }
            control.setManualSignal(site.level(), tower, target, clear);
            invalidate(tower.id());
            return ok(clear ? "Clear requested for " + control.equipmentName(target.pos()) + "." : "Signal lever returned to Stop.");
        }
        boolean reverse = "reverse".equals(request.position());
        if (!reverse && !"normal".equals(request.position())) return error(400, "Choose Normal or Reverse.");
        if (!CtcWebPanel.operable(site.level(), target)) return error(409, "That turnout or its track is unavailable.");
        boolean queued = !TrafficControl.pointReady(site.level(), target.rail());
        String reason = control.setManualPoint(site.level(), tower, target, reverse);
        invalidate(tower.id());
        if (!reason.isEmpty()) return error(409, reason + ".");
        String alignment = reverse ? "Reverse" : "Normal";
        return ok(queued ? "Turnout command queued for " + alignment + "." : "Turnout set to " + alignment + ".");
    }

    private void invalidate(UUID tower) {
        // Retain the survey tickets and force a fresh snapshot on the next read.
        var sample = samples.get(tower);
        if (sample != null) samples.put(tower, new Sample(server.getTickCount() - POLL_CACHE_TICKS, sample.survey(), sample.panel()));
    }

    private static Reply ok(String message) { return json(200, new CommandResult(message, true)); }

    private static Reply error(int status, String message) { return json(status, new ErrorBody(message)); }

    private static Reply json(int status, Object body) {
        return new Reply(status, "application/json; charset=utf-8", JSON.toJson(body).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public synchronized void close() {
        closed = true;
        listeners.forEach(listener -> listener.stop(0));
        workers.shutdownNow();
    }
}
