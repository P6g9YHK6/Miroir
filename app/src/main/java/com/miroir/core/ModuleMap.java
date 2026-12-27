package com.miroir.core;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a build is made of, written from its modules: a Mermaid graph from sources to targets,
 * and a table of what each target plays. Codecs and formats still inside the app show dashed.
 */
public final class ModuleMap {
    private final List<Module> modules;
    private final Set<String> ids = new LinkedHashSet<>();

    public ModuleMap(List<Module> modules) {
        this.modules = modules;
        for (Module m : modules) ids.add(m.id());
    }

    private <T> List<T> of(Class<T> type) {
        List<T> out = new ArrayList<>();
        for (Module m : modules) if (type.isInstance(m)) out.add(type.cast(m));
        return out;
    }

    /** The graph and the table, as Markdown. */
    public String markdown() {
        return "```mermaid\n" + graph() + "```\n\n" + table();
    }

    String graph() {
        // The codecs and formats named anywhere, modules or not
        Set<String> codecs = new LinkedHashSet<>(), formats = new LinkedHashSet<>();
        for (AudioCodec c : of(AudioCodec.class)) codecs.add(c.id());
        for (Format f : of(Format.class)) { formats.add(f.id()); codecs.addAll(f.carries()); }
        for (Target t : of(Target.class)) {
            formats.addAll(t.plays().keySet());
            for (List<String> c : t.plays().values()) codecs.addAll(c);
        }
        Set<String> sorted = new LinkedHashSet<>();
        for (String c : Codecs.VIDEO) if (codecs.contains(c)) sorted.add(c);
        for (String c : Codecs.AUDIO) if (codecs.contains(c)) sorted.add(c);
        codecs = sorted;

        StringBuilder g = new StringBuilder("flowchart LR\n");
        group(g, "Sources", ids(of(SoundSource.class)));
        group(g, "Mods", ids(of(Mod.class)));
        group(g, "Codecs", codecs);
        group(g, "Formats", formats);
        group(g, "Targets", ids(of(Target.class)));
        for (SoundSource s : of(SoundSource.class)) {
            for (String c : codecs) if (Codecs.AUDIO.contains(c)) g.append("    ").append(s.id()).append(" --> ").append(c).append('\n');
        }
        for (Mod m : of(Mod.class)) {
            for (String c : codecs) if (Codecs.VIDEO.contains(c)) g.append("    ").append(m.id()).append(" -. draws on .-> ").append(c).append('\n');
        }
        for (Format f : of(Format.class)) {
            for (String c : f.carries()) g.append("    ").append(c).append(" --> ").append(f.id()).append('\n');
        }
        for (Target t : of(Target.class)) {
            for (Map.Entry<String, List<String>> e : t.plays().entrySet()) {
                g.append("    ").append(e.getKey()).append(" -->|").append(codecText(e.getValue())).append("| ").append(t.id()).append('\n');
            }
        }
        Set<String> inApp = new LinkedHashSet<>(codecs);
        inApp.addAll(formats);
        inApp.removeAll(ids);
        if (!inApp.isEmpty()) {
            g.append("    classDef app stroke-dasharray: 4 4\n    class ").append(String.join(",", inApp)).append(" app\n");
        }
        return g.toString();
    }

    private static void group(StringBuilder g, String name, Set<String> items) {
        if (items.isEmpty()) return;
        g.append("    subgraph ").append(name).append('\n');
        for (String i : items) g.append("        ").append(i).append('\n');
        g.append("    end\n");
    }

    private static Set<String> ids(List<? extends Module> list) {
        Set<String> out = new LinkedHashSet<>();
        for (Module m : list) out.add(m.id());
        return out;
    }

    /** "h264 + opus or aac": the picture's codecs, then the sound's, each a choice. */
    static String codecText(List<String> codecs) {
        List<String> video = new ArrayList<>(), audio = new ArrayList<>();
        for (String c : codecs) (Codecs.AUDIO.contains(c) ? audio : video).add(c);
        String v = String.join(" or ", video), a = String.join(" or ", audio);
        return v.isEmpty() ? a : a.isEmpty() ? v : v + " + " + a;
    }

    String table() {
        List<Target> targets = of(Target.class);
        if (targets.isEmpty()) return "No target is a module yet.\n";
        Set<String> formats = new LinkedHashSet<>();
        for (Target t : targets) formats.addAll(t.plays().keySet());
        StringBuilder b = new StringBuilder("| Target |");
        for (String f : formats) b.append(' ').append(f).append(" |");
        b.append("\n|---|");
        for (int i = 0; i < formats.size(); i++) b.append("---|");
        b.append('\n');
        for (Target t : targets) {
            b.append("| ").append(t.id()).append(" |");
            for (String f : formats) {
                List<String> c = t.plays().get(f);
                b.append(' ').append(c == null ? "no" : codecText(c)).append(" |");
            }
            b.append('\n');
        }
        return b.toString();
    }
}
