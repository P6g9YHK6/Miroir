package com.miroir.plugintool;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Finds classes that would throw AbstractMethodError on a phone: below API 24, D8 moves an
 * interface's default methods to a companion class ({@code I$-CC}) and gives every class
 * implementing it a forwarder, but only if it saw the interface while dexing that class. A
 * module or plugin dexed without core on its classpath has none, and crashes when called.
 * Reads dex files, APKs and packages (.miroir); context files only lend their classes.
 */
final class DexCheck {
    private static final int NO_INDEX = -1, ACC_INTERFACE = 0x200, ACC_ABSTRACT = 0x400, ACC_STATIC = 0x8;

    private static final class Cls {
        String superName;
        final List<String> interfaces = new ArrayList<>();
        int access;
        /** Virtual methods, name + descriptor, and whether each has code */
        final Map<String, Boolean> virtuals = new HashMap<>();
        /** Static methods, name + descriptor */
        final Set<String> statics = new HashSet<>();
        boolean checked;
    }

    private final Map<String, Cls> classes = new HashMap<>();
    /** Every string in the targets' dex files, class names as descriptors among them */
    private final Set<String> strings = new HashSet<>();

    /** The problems in {@code targets}, one line each; none when the list is empty. */
    static List<String> check(List<Path> targets, List<Path> context) throws IOException {
        return check(targets, context, List.of());
    }

    /** And none of {@code absent} (strings, or classes as descriptors) in them: what release builds must not have. */
    static List<String> check(List<Path> targets, List<Path> context, List<String> absent) throws IOException {
        DexCheck d = new DexCheck();
        for (Path p : context) d.read(p, false);
        for (Path p : targets) d.read(p, true);
        List<String> out = d.problems();
        for (String a : absent) if (d.strings.contains(a)) out.add(a + " is in it");
        return out;
    }

    private void read(Path file, boolean checked) throws IOException {
        if (file.toString().endsWith(".dex")) {
            parse(Files.readAllBytes(file), checked);
            return;
        }
        try (ZipInputStream z = new ZipInputStream(Files.newInputStream(file))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                if (!e.isDirectory() && e.getName().matches("classes\\d*\\.dex")) parse(readAll(z), checked);
            }
        }
    }

    private List<String> problems() {
        Set<String> out = new TreeSet<>();
        for (Map.Entry<String, Cls> e : classes.entrySet()) {
            Cls c = e.getValue();
            if (!c.checked || (c.access & (ACC_INTERFACE | ACC_ABSTRACT)) != 0) continue;
            for (String iface : allInterfaces(e.getKey())) {
                for (String m : defaults(iface)) {
                    if (!implemented(e.getKey(), m)) out.add(name(e.getKey()) + " lacks " + name(iface) + "." + m + " (dexed without " + name(iface) + " on its classpath)");
                }
            }
        }
        return new ArrayList<>(out);
    }

    /** The default methods D8 moved to the interface's companion */
    private Set<String> defaults(String iface) {
        Set<String> out = new HashSet<>();
        Cls i = classes.get(iface), cc = classes.get(iface.substring(0, iface.length() - 1) + "$-CC;");
        if (i == null || cc == null) return out;
        String self = "(" + iface;
        for (String s : cc.statics) {
            int paren = s.indexOf('(');
            if (!s.startsWith(self, paren)) continue;
            // D8 names them $default$name; older ones kept the name
            String n = s.substring(0, paren);
            if (n.startsWith("$default$")) n = n.substring(9);
            String m = n + "(" + s.substring(paren + self.length());
            if (Boolean.FALSE.equals(i.virtuals.get(m))) out.add(m);
        }
        return out;
    }

    private Set<String> allInterfaces(String cls) {
        Set<String> out = new HashSet<>();
        List<String> todo = new ArrayList<>();
        for (String c = cls; c != null && classes.containsKey(c); c = classes.get(c).superName) todo.addAll(classes.get(c).interfaces);
        while (!todo.isEmpty()) {
            String i = todo.remove(todo.size() - 1);
            if (!out.add(i)) continue;
            Cls ic = classes.get(i);
            if (ic != null) todo.addAll(ic.interfaces);
        }
        return out;
    }

    private boolean implemented(String cls, String method) {
        // The framework, past what was read, has none of these methods
        for (Cls k = classes.get(cls); k != null; k = k.superName == null ? null : classes.get(k.superName)) {
            if (Boolean.TRUE.equals(k.virtuals.get(method))) return true;
        }
        return false;
    }

    private static String name(String descriptor) {
        return descriptor.substring(1, descriptor.length() - 1).replace('/', '.');
    }

    // ---- The dex format ------------------------------------------------------------------------

    private void parse(byte[] dex, boolean checked) throws IOException {
        if (dex.length < 0x70 || dex[0] != 'd' || dex[1] != 'e' || dex[2] != 'x') throw new IOException("Not a dex file");
        ByteBuffer b = ByteBuffer.wrap(dex).order(ByteOrder.LITTLE_ENDIAN);
        String[] strings = new String[b.getInt(0x38)];
        for (int i = 0, off = b.getInt(0x3C); i < strings.length; i++) strings[i] = string(dex, b.getInt(off + 4 * i));
        if (checked) this.strings.addAll(java.util.Arrays.asList(strings));
        String[] types = new String[b.getInt(0x40)];
        for (int i = 0, off = b.getInt(0x44); i < types.length; i++) types[i] = strings[b.getInt(off + 4 * i)];
        String[] protos = new String[b.getInt(0x48)];
        for (int i = 0, off = b.getInt(0x4C); i < protos.length; i++) {
            int p = off + 12 * i;
            StringBuilder s = new StringBuilder("(");
            for (String t : typeList(b, b.getInt(p + 8), types)) s.append(t);
            protos[i] = s.append(')').append(types[b.getInt(p + 4)]).toString();
        }
        String[] methods = new String[b.getInt(0x58)];
        for (int i = 0, off = b.getInt(0x5C); i < methods.length; i++) {
            int p = off + 8 * i;
            methods[i] = strings[b.getInt(p + 4)] + protos[b.getShort(p + 2) & 0xFFFF];
        }
        for (int i = 0, n = b.getInt(0x60), off = b.getInt(0x64); i < n; i++) {
            int p = off + 32 * i;
            Cls c = new Cls();
            c.checked = checked;
            c.access = b.getInt(p + 4);
            int sup = b.getInt(p + 8);
            c.superName = sup == NO_INDEX ? null : types[sup];
            c.interfaces.addAll(typeList(b, b.getInt(p + 12), types));
            int data = b.getInt(p + 24);
            if (data != 0) classData(dex, data, methods, c);
            classes.putIfAbsent(types[b.getInt(p)], c);
        }
    }

    private static void classData(byte[] dex, int at, String[] methods, Cls c) {
        int[] pos = {at};
        int sFields = uleb(dex, pos), iFields = uleb(dex, pos), direct = uleb(dex, pos), virtual = uleb(dex, pos);
        for (int i = 0; i < 2 * (sFields + iFields); i++) uleb(dex, pos);
        for (int k = 0; k < 2; k++) {
            int idx = 0;
            for (int i = 0, n = k == 0 ? direct : virtual; i < n; i++) {
                idx += uleb(dex, pos);
                int access = uleb(dex, pos), code = uleb(dex, pos);
                if (k == 1) c.virtuals.put(methods[idx], code != 0);
                else if ((access & ACC_STATIC) != 0) c.statics.add(methods[idx]);
            }
        }
    }

    private static List<String> typeList(ByteBuffer b, int off, String[] types) {
        List<String> out = new ArrayList<>();
        if (off == 0) return out;
        for (int i = 0, n = b.getInt(off); i < n; i++) out.add(types[b.getShort(off + 4 + 2 * i) & 0xFFFF]);
        return out;
    }

    private static int uleb(byte[] d, int[] pos) {
        int v = 0;
        for (int shift = 0; ; shift += 7) {
            int x = d[pos[0]++] & 0xFF;
            v |= (x & 0x7F) << shift;
            if (x < 0x80) return v;
        }
    }

    /** Modified UTF-8, which is all ASCII in descriptors and member names that matter here */
    private static String string(byte[] d, int off) {
        int[] pos = {off};
        uleb(d, pos);
        int end = pos[0];
        while (d[end] != 0) end++;
        return new String(d, pos[0], end - pos[0], StandardCharsets.UTF_8);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
        return o.toByteArray();
    }
}
