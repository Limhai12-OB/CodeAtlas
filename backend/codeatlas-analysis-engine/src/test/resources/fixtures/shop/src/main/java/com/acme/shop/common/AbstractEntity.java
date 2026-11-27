package com.acme.shop.common;

public abstract class AbstractEntity {

    protected Long id;

    public Long getId() {
        return id;
    }

    public boolean isNew() {
        return id == null;
    }
}
