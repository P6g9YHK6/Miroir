package com.miroir.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One box on the map of a build ({@link ModuleMap}): a module, or a part still inside the app,
 * declared with the same facts until it becomes a module.
 */
public final class Part {
    public enum Kind { SOURCE, MOD, CODEC, FORMAT, TARGET, ACCESS, CONTROLLER, APP }

    public static final String PICTURE = "picture", SOUND = "sound";

    public final Kind kind;
    public final String id, label;
    /** Sources and codecs: {@link #PICTURE} or {@link #SOUND} */
    public final String media;
    /** Formats: what each path carries */
    public final Map<String, List<String>> paths;
    /** Targets: the formats played, each with the codecs taken in it */
    public final Map<String, List<String>> plays;
    /** Targets: the apps and devices it works with */
    public final List<Use> uses;
    /** Inside a module, or still in the app */
    public final boolean module;
    /** Targets: viewers go through Access; may control the phone. Formats: report their viewers' pace. */
    public boolean access, controls, pace;
    /** Mods: a kind its media's composer adds, drawn inside the composer's box */
    public boolean composer;
    /** Sources and codecs: what auto quality changes in it, from {@link Tuned} */
    public int tuned;
    /** Controllers: the source acted on. Access and controllers: the second line of the box. */
    public String drives, note = "";

    private Part(Kind kind, String id, String label, String media, Map<String, List<String>> paths,
                 Map<String, List<String>> plays, List<Use> uses, boolean module) {
        this.kind = kind;
        this.id = id;
        this.label = label;
        this.media = media;
        this.paths = paths;
        this.plays = plays;
        this.uses = uses;
        this.module = module;
    }

    private static Part simple(Kind kind, Module m) {
        return new Part(kind, m.id(), m.label(), null, NONE, NONE, Collections.emptyList(), true);
    }

    private static final Map<String, List<String>> NONE = Collections.emptyMap();

    public static Part source(String id, String label, String media) {
        return new Part(Kind.SOURCE, id, label, media, NONE, NONE, Collections.emptyList(), false);
    }

    public static Part mod(String id, String label) {
        return new Part(Kind.MOD, id, label, PICTURE, NONE, NONE, Collections.emptyList(), false);
    }

    /** A kind of mod a composer adds, for {@code media}'s composer. */
    public static Part composed(String id, String label, String media) {
        Part p = new Part(Kind.MOD, id, label, media, NONE, NONE, Collections.emptyList(), true);
        p.composer = true;
        return p;
    }

    public static Part codec(String id, String label, String media) {
        return new Part(Kind.CODEC, id, label, media, NONE, NONE, Collections.emptyList(), false);
    }

    /** {@code pathsAndCodecs}: a path, then the codecs it carries, comma-separated; again for each path. */
    public static Part format(String id, String label, String... pathsAndCodecs) {
        return new Part(Kind.FORMAT, id, label, null, pairs(pathsAndCodecs), NONE, Collections.emptyList(), false);
    }

    /** {@code formatsAndCodecs}: a format, then the codecs it takes in it, comma-separated; again for each. */
    public static Part target(String id, String label, List<Use> uses, String... formatsAndCodecs) {
        return new Part(Kind.TARGET, id, label, null, NONE, pairs(formatsAndCodecs), uses, false);
    }

    private static Map<String, List<String>> pairs(String... kv) {
        Map<String, List<String>> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], Arrays.asList(kv[i + 1].split(",")));
        return m;
    }

    /** The same facts, as a module declares them; null for a hidden one. */
    public static Part of(Module m, String targetLabel) {
        Part p = part(m, targetLabel);
        if (p != null) p.tuned = m.tuned();
        return p;
    }

    private static Part part(Module m, String targetLabel) {
        if (!m.onMap()) return null;
        if (m instanceof Access) { Part p = simple(Kind.ACCESS, m); p.note = ((Access) m).note(); return p; }
        if (m instanceof Controller) {
            Part p = simple(Kind.CONTROLLER, m);
            p.drives = ((Controller) m).drives();
            p.note = ((Controller) m).note();
            return p;
        }
        if (m instanceof AppFeature) return simple(Kind.APP, m);
        if (m instanceof Camera || m instanceof Screen) return new Part(Kind.SOURCE, m.id(), m.label(), PICTURE, NONE, NONE, Collections.emptyList(), true);
        // A kind of mod sits in its composer, even one that also lays out the cameras or records the microphone
        if (m instanceof ModKind) {
            Part p = new Part(Kind.MOD, m.id(), m.label(), m instanceof AudioMod ? SOUND : PICTURE, NONE, NONE, Collections.emptyList(), true);
            p.composer = true;
            return p;
        }
        if (m instanceof SoundSource) return new Part(Kind.SOURCE, m.id(), m.label(), SOUND, NONE, NONE, Collections.emptyList(), true);
        if (m instanceof CameraLayout) return new Part(Kind.MOD, m.id(), m.label(), PICTURE, NONE, NONE, Collections.emptyList(), true);
        if (m instanceof AudioCodec) return new Part(Kind.CODEC, m.id(), m.label(), SOUND, NONE, NONE, Collections.emptyList(), true);
        if (m instanceof VideoCodec || m instanceof ImageCodec) return new Part(Kind.CODEC, m.id(), m.label(), PICTURE, NONE, NONE, Collections.emptyList(), true);
        if (m instanceof Format) {
            Format f = (Format) m;
            Map<String, List<String>> paths = new LinkedHashMap<>();
            for (String p : f.paths()) paths.put(p, f.carries(p));
            Part p = new Part(Kind.FORMAT, m.id(), m.label(), null, paths, NONE, Collections.emptyList(), true);
            p.pace = f.reportsPace();
            return p;
        }
        if (m instanceof Rtp) {
            Rtp r = (Rtp) m;
            Part p = new Part(Kind.FORMAT, m.id(), m.label(), null, Collections.singletonMap(r.route(), r.carries()), NONE, Collections.emptyList(), true);
            p.pace = r.reportsPace();
            return p;
        }
        if (m instanceof Muxer) {
            Muxer x = (Muxer) m;
            return new Part(Kind.FORMAT, m.id(), m.label(), null, Collections.singletonMap(x.route(), x.carries()), NONE, Collections.emptyList(), true);
        }
        if (m instanceof Target) {
            Target t = (Target) m;
            Part p = new Part(Kind.TARGET, m.id(), targetLabel, null, NONE, t.plays(), t.worksWith(), true);
            p.access = t.throughAccess();
            p.controls = t.controls();
            return p;
        }
        return null;
    }

    /** What a target works with: apps and devices, and what they take. */
    public static final class Use {
        public final String label, note;
        /** Checked by a test; drawn dotted when not */
        public final boolean tested;

        public Use(String label, String note, boolean tested) {
            this.label = label;
            this.note = note;
            this.tested = tested;
        }

        public static List<Use> list(Use... uses) { return new ArrayList<>(Arrays.asList(uses)); }
    }
}
