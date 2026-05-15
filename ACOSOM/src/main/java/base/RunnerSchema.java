package base;

import java.util.*;

public interface RunnerSchema {
    String id();                 // stable key, e.g. "ACO"
    String displayName();         // UI label
    boolean isEpoch();            // matches your Run.isEpoch

    Class<?> mainClass();

    /** Default args for this runner (what you currently hardcode in buildBaseRuns). */
    String[] defaultArgs();

    /** Parameter definitions for UI generation. */
    List<Param<?>> params();

    /**
     * Apply a UI param-value map to args. Minimal contract:
     * - update existing args if the flag is present
     * - otherwise append flag/value
     */
    default String[] apply(Map<String, Object> values) {
        List<String> out = new ArrayList<>(Arrays.asList(defaultArgs()));
        for (Param<?> p : params()) {
            Object v = values.getOrDefault(p.key, p.defaultValue);
            p.applyToArgs(out, v);
        }
        return out.toArray(new String[0]);
    }

    // ---------------- Param types ----------------

    abstract class Param<T> {
        public final String key;          // internal key, e.g. "alpha"
        public final String label;        // UI label, e.g. "Alpha"
        public final String flag;         // CLI flag, e.g. "--alpha"
        public final T defaultValue;

        protected Param(String key, String label, String flag, T defaultValue) {
            this.key = key;
            this.label = label;
            this.flag = flag;
            this.defaultValue = defaultValue;
        }

        public abstract void applyToArgs(List<String> args, Object value);

        protected static int indexOfFlag(List<String> args, String flag) {
            for (int i = 0; i < args.size(); i++) if (flag.equals(args.get(i))) return i;
            return -1;
        }

        protected static void setOrAppend(List<String> args, String flag, String value) {
            int idx = indexOfFlag(args, flag);
            if (idx >= 0 && idx + 1 < args.size()) args.set(idx + 1, value);
            else { args.add(flag); args.add(value); }
        }
    }

    final class IntParam extends Param<Integer> {
        public final int min, max;
        public IntParam(String key, String label, String flag, int def, int min, int max) {
            super(key, label, flag, def);
            this.min = min; this.max = max;
        }
        @Override public void applyToArgs(List<String> args, Object value) {
            int v = (value instanceof Number) ? ((Number)value).intValue() : Integer.parseInt(value.toString());
            setOrAppend(args, flag, String.valueOf(v));
        }
    }

    final class DoubleParam extends Param<Double> {
        public final double min, max;
        public DoubleParam(String key, String label, String flag, double def, double min, double max) {
            super(key, label, flag, def);
            this.min = min; this.max = max;
        }
        @Override public void applyToArgs(List<String> args, Object value) {
            double v = (value instanceof Number) ? ((Number)value).doubleValue() : Double.parseDouble(value.toString());
            setOrAppend(args, flag, Double.toString(v));
        }
    }

    final class BoolParam extends Param<Boolean> {
        public BoolParam(String key, String label, String flag, boolean def) {
            super(key, label, flag, def);
        }
        @Override public void applyToArgs(List<String> args, Object value) {
            boolean v = (value instanceof Boolean) ? (Boolean)value : Boolean.parseBoolean(value.toString());
            setOrAppend(args, flag, v ? "true" : "false");
        }
    }

    /**
     * Boolean that serializes as 0/1 (because many of your runners parse "1"/"0" OR int!=0).
     */
    final class Bool01Param extends Param<Boolean> {
        public Bool01Param(String key, String label, String flag, boolean def) {
            super(key, label, flag, def);
        }
        @Override public void applyToArgs(List<String> args, Object value) {
            boolean v;
            if (value instanceof Boolean) v = (Boolean) value;
            else {
                String s = String.valueOf(value).trim();
                v = "1".equals(s) || "true".equalsIgnoreCase(s);
            }
            setOrAppend(args, flag, v ? "1" : "0");
        }
    }

    final class LongParam extends Param<Long> {
        public LongParam(String key, String label, String flag, long def) {
            super(key, label, flag, def);
        }
        @Override public void applyToArgs(List<String> args, Object value) {
            long v = (value instanceof Number) ? ((Number)value).longValue() : Long.parseLong(value.toString());
            setOrAppend(args, flag, String.valueOf(v));
        }
    }

    final class StringParam extends Param<String> {
        public StringParam(String key, String label, String flag, String def) {
            super(key, label, flag, def);
        }
        @Override public void applyToArgs(List<String> args, Object value) {
            String v = (value == null) ? "" : String.valueOf(value);
            setOrAppend(args, flag, v);
        }
    }

    final class ChoiceParam extends Param<String> {
        public final List<String> choices;
        public ChoiceParam(String key, String label, String flag, String def, String... choices) {
            super(key, label, flag, def);
            this.choices = List.of(choices);
        }
        @Override public void applyToArgs(List<String> args, Object value) {
            String v = String.valueOf(value);
            setOrAppend(args, flag, v);
        }
    }
}