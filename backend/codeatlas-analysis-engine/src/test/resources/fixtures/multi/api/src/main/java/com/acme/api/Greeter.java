package com.acme.api;

public interface Greeter {

    String greet(String name);

    class Default implements Greeter {
        @Override
        public String greet(String name) {
            return "Hello " + name;
        }
    }
}
