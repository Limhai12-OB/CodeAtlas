package dev.codeatlas.assistant.internal;

/** Lets tests outside this package reuse the fixture archive. */
public final class AssistantFixtureAccess {

    private AssistantFixtureAccess() {
    }

    public static byte[] zip() {
        return AssistantFixture.zip();
    }
}
