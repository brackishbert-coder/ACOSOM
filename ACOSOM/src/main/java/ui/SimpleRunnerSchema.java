
package ui;

import base.RunnerSchema;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class SimpleRunnerSchema implements RunnerSchema {

    private final String id;
    private final String displayName;
    private final boolean isEpoch;
    private final Class<?> mainClass;
    private final String[] defaultArgs;

    private final List<Param<?>> params = new ArrayList<>();

    public SimpleRunnerSchema(String id, String displayName, Class<?> mainClass, boolean isEpoch, String... defaultArgs) {
        this.id = id;
        this.displayName = displayName;
        this.mainClass = mainClass;
        this.isEpoch = isEpoch;
        this.defaultArgs = (defaultArgs == null) ? new String[0] : defaultArgs;
    }

    @Override public String id() { return id; }
    @Override public String displayName() { return displayName; }
    @Override public boolean isEpoch() { return isEpoch; }
    @Override public Class<?> mainClass() { return mainClass; }
    @Override public String[] defaultArgs() { return defaultArgs; }

    @Override public List<Param<?>> params() { return Collections.unmodifiableList(params); }

    // ---------------- Builder helpers ----------------

    private static String keyFromFlag(String flag) {
        if (flag == null) return "";
        String f = flag.trim();
        while (f.startsWith("-")) f = f.substring(1);
        return f;
    }

    public SimpleRunnerSchema intParam(String flag, String label, int def, int min, int max) {
        params.add(new RunnerSchema.IntParam(keyFromFlag(flag), label, flag, def, min, max));
        return this;
    }

    public SimpleRunnerSchema doubleParam(String flag, String label, double def, double min, double max) {
        params.add(new RunnerSchema.DoubleParam(keyFromFlag(flag), label, flag, def, min, max));
        return this;
    }

    public SimpleRunnerSchema boolParam(String flag, String label, boolean def) {
        params.add(new RunnerSchema.BoolParam(keyFromFlag(flag), label, flag, def));
        return this;
    }

    public SimpleRunnerSchema bool01Param(String flag, String label, boolean def) {
        params.add(new RunnerSchema.Bool01Param(keyFromFlag(flag), label, flag, def));
        return this;
    }

    public SimpleRunnerSchema longParam(String flag, String label, long def) {
        params.add(new RunnerSchema.LongParam(keyFromFlag(flag), label, flag, def));
        return this;
    }

    public SimpleRunnerSchema stringParam(String flag, String label, String def) {
        params.add(new RunnerSchema.StringParam(keyFromFlag(flag), label, flag, def));
        return this;
    }

    public SimpleRunnerSchema choiceParam(String flag, String label, String def, String... choices) {
        params.add(new RunnerSchema.ChoiceParam(keyFromFlag(flag), label, flag, def, choices));
        return this;
    }
}