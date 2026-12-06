package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Track geometry surveyed from the world, without live occupancy or movement authority. */
record SavedTrafficDiagram(UUID tower, List<Node> nodes, List<Section> sections, boolean complete) {
    record Node(TrafficControl.Device device, int anchor, boolean local, Vec3 travel, boolean reversed) {
        static final Codec<Node> CODEC = RecordCodecBuilder.create(i -> i.group(
            TrafficControl.Device.CODEC.fieldOf("device").forGetter(Node::device),
            Codec.INT.fieldOf("anchor").forGetter(Node::anchor),
            Codec.BOOL.fieldOf("local").forGetter(Node::local),
            Vec3.CODEC.fieldOf("travel").forGetter(Node::travel),
            Codec.BOOL.optionalFieldOf("reversed", false).forGetter(Node::reversed)
        ).apply(i, Node::new));
    }

    record Section(int from, int to, double length, boolean external, int outward, List<TrafficDiagram.Label> stations,
                   Optional<TrafficDiagram.Terminal> terminal, List<Integer> trace, List<TrafficDiagram.Train> trains,
                   TrackProtection.Status protection) {
        static final Codec<Section> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("from").forGetter(Section::from),
            Codec.INT.fieldOf("to").forGetter(Section::to),
            Codec.DOUBLE.fieldOf("length").forGetter(Section::length),
            Codec.BOOL.fieldOf("external").forGetter(Section::external),
            Codec.INT.fieldOf("outward").forGetter(Section::outward),
            TrafficDiagram.Label.CODEC.listOf().fieldOf("stations").forGetter(Section::stations),
            TrafficDiagram.Terminal.CODEC.optionalFieldOf("terminal").forGetter(Section::terminal),
            Codec.INT.listOf().fieldOf("trace").forGetter(Section::trace),
            TrafficDiagram.Train.CODEC.listOf().optionalFieldOf("trains", List.of()).forGetter(Section::trains),
            Codec.STRING.xmap(TrackProtection.Status::valueOf, TrackProtection.Status::name)
                .optionalFieldOf("protection", TrackProtection.Status.OPEN).forGetter(Section::protection)
        ).apply(i, Section::new));

        TrafficDiagram.Edge edge(TrafficDiagram.@Nullable Edge live) {
            String occupied = trains.stream().map(TrafficDiagram.Train::name).distinct()
                .collect(java.util.stream.Collectors.joining(" / "));
            return new TrafficDiagram.Edge(from, to, length, live == null || live.unknown(), occupied,
                external, outward, stations, terminal.orElse(null), live != null && live.unselectedFrom(),
                live != null && live.unselectedTo(), trace.stream().mapToInt(Integer::intValue).toArray(),
                protection, live == null ? List.of() : live.spans(), trains);
        }

        Section observe(TrafficDiagram.@Nullable Edge live) {
            if (live == null || live.unknown() && live.trains().isEmpty()) return this;
            return new Section(from, to, length, external, outward, stations, terminal, trace, live.trains(), live.protection());
        }

        Section retainObservation(Section previous) {
            return new Section(from, to, length, external, outward, stations, terminal, trace, previous.trains(), previous.protection());
        }
    }

    static final Codec<SavedTrafficDiagram> CODEC = RecordCodecBuilder.create(i -> i.group(
        UUIDUtil.CODEC.fieldOf("tower").forGetter(SavedTrafficDiagram::tower),
        Node.CODEC.listOf().fieldOf("nodes").forGetter(SavedTrafficDiagram::nodes),
        Section.CODEC.listOf().fieldOf("sections").forGetter(SavedTrafficDiagram::sections),
        Codec.BOOL.fieldOf("complete").forGetter(SavedTrafficDiagram::complete)
    ).apply(i, SavedTrafficDiagram::new));

    boolean matches(List<TrafficControl.DeviceView> paired) {
        return nodes.stream().filter(node -> !node.local()).map(Node::device).toList()
            .equals(paired.stream().map(TrafficControl.DeviceView::device).toList());
    }

    private record SectionKey(UUID from, @Nullable UUID to, List<Integer> trace) {
        static SectionKey of(List<TrafficControl.DeviceView> devices, TrafficDiagram.Edge edge) {
            return new SectionKey(devices.get(edge.from()).device().id(),
                edge.to() < 0 ? null : devices.get(edge.to()).device().id(), SavedTrafficDiagram.trace(edge));
        }
    }

    static SavedTrafficDiagram capture(UUID tower, TrafficDiagram.Diagram diagram) {
        var nodes = new ArrayList<Node>();
        for (int i = 0; i < diagram.devices().size(); i++) {
            var view = diagram.devices().get(i);
            nodes.add(new Node(view.device(), diagram.anchors().get(i), view.local(), diagram.travel().get(i),
                view.local() && view.reversed()));
        }
        boolean complete = diagram.missingChunks().isEmpty();
        var sections = diagram.edges().stream().filter(edge -> complete || edge.terminal() == null || !edge.external() || !edge.unknown())
            .map(edge -> new Section(edge.from(), edge.to(), edge.length(), edge.external(), edge.outward(), edge.stations(),
                Optional.ofNullable(edge.terminal()), trace(edge), edge.trains(), edge.protection())).toList();
        return new SavedTrafficDiagram(tower, List.copyOf(nodes), sections, complete);
    }

    private static List<Integer> trace(TrafficDiagram.Edge edge) { return Arrays.stream(edge.trace()).boxed().toList(); }

    private Map<SectionKey, TrafficDiagram.Edge> sectionsByKey(TrafficDiagram.Diagram live) {
        Map<SectionKey, TrafficDiagram.Edge> result = new HashMap<>();
        for (var edge : live.edges()) result.put(SectionKey.of(live.devices(), edge), edge);
        return result;
    }

    private SectionKey key(Section section) {
        return new SectionKey(nodes.get(section.from()).device().id(),
            section.to() < 0 ? null : nodes.get(section.to()).device().id(), section.trace());
    }

    SavedTrafficDiagram observe(TrafficDiagram.Diagram live) {
        var liveSections = sectionsByKey(live);
        Map<UUID, TrafficControl.DeviceView> available = new HashMap<>();
        for (var view : live.devices()) if (view.local()) available.put(view.device().id(), view);
        var observedNodes = nodes.stream().map(node -> {
            var view = available.get(node.device().id());
            return view == null ? node : new Node(node.device(), node.anchor(), true, node.travel(), view.reversed());
        }).toList();
        return new SavedTrafficDiagram(tower, observedNodes,
            sections.stream().map(section -> section.observe(liveSections.get(key(section)))).toList(), complete);
    }

    SavedTrafficDiagram retainUnknown(SavedTrafficDiagram previous, TrafficDiagram.Diagram live) {
        var liveSections = sectionsByKey(live);
        Map<SectionKey, Section> old = new HashMap<>();
        for (var section : previous.sections) old.put(previous.key(section), section);
        var remembered = sections.stream().map(section -> {
            var key = key(section);
            var observed = liveSections.get(key);
            var prior = old.get(key);
            return prior != null && observed != null && observed.unknown() && observed.trains().isEmpty()
                ? section.retainObservation(prior) : section;
        }).toList();
        return new SavedTrafficDiagram(tower, nodes, remembered, complete);
    }

    TrafficDiagram.Diagram restore(TrafficDiagram.Diagram live) {
        Map<UUID, TrafficControl.DeviceView> liveDevices = new HashMap<>();
        for (var view : live.devices()) liveDevices.put(view.device().id(), view);
        var liveSections = sectionsByKey(live);
        var devices = nodes.stream().map(node -> liveDevices.getOrDefault(node.device().id(),
            new TrafficControl.DeviceView(node.device(), TrafficControl.Aspect.STOP, node.reversed(), "Track unloaded", node.local()))).toList();
        var edges = sections.stream().map(section -> section.edge(liveSections.get(key(section)))).toList();
        return new TrafficDiagram.Diagram(devices, nodes.stream().map(Node::anchor).toList(), edges,
            nodes.stream().map(Node::travel).toList(), live.missingChunks());
    }
}
