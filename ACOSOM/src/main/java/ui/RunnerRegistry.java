package ui;

import java.util.List;

import base.RunnerSchema;

public final class RunnerRegistry {
    private RunnerRegistry() {}

    public static List<RunnerSchema> all() {
        return List.of(
            // , new SomSchema()
            // , new SpeciesAntSchema()
        );
    }
}