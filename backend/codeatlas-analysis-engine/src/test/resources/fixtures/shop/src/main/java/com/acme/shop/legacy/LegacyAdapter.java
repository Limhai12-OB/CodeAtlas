package com.acme.shop.legacy;

public class LegacyAdapter {

    public void sync() {
        UnknownHelper.doThing();
        Runnable task = new Runnable() {
            @Override
            public void run() {
                helper();
            }
        };
        task.run();
    }

    private void helper() {
    }
}
