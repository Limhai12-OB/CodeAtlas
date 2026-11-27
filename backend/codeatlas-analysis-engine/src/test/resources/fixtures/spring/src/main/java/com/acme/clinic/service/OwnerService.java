package com.acme.clinic.service;

import com.acme.clinic.domain.Owner;
import java.util.List;

public interface OwnerService {
    List<Owner> findAll();
    Owner find(long id);
    Owner save(Owner owner);
}
