package net.minecraft.resources;

import java.util.Objects;
import java.util.regex.Pattern;

/** STUB headless: id "namespace:path" con validazione simile a vanilla. */
public final class ResourceLocation {
    private static final Pattern VALID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9/._-]+");
    private final String value;

    private ResourceLocation(String value) { this.value = value; }

    public static ResourceLocation tryParse(String s) {
        if (s == null) return null;
        String v = s.contains(":") ? s : "minecraft:" + s;
        return VALID.matcher(v).matches() ? new ResourceLocation(v) : null;
    }

    @Override public String toString() { return value; }
    @Override public boolean equals(Object o) {
        return o instanceof ResourceLocation r && value.equals(r.value);
    }
    @Override public int hashCode() { return Objects.hash(value); }
}
