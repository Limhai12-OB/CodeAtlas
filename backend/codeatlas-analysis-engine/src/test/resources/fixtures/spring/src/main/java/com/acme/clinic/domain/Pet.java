package com.acme.clinic.domain;

import jakarta.persistence.Entity;
import jakarta.persistence.ManyToOne;

@Entity
public class Pet {

    @ManyToOne
    private Owner owner;

    @ManyToOne
    private PetType type;
}
