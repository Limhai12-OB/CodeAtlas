package com.acme.client;

import com.acme.api.Greeter;

public class Client {

    private final Greeter greeter = new Greeter.Default();

    public String run() {
        return greeter.greet("world");
    }
}
