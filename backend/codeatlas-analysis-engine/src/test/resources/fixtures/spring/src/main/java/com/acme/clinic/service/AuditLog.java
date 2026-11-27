package com.acme.clinic.service;

import com.acme.clinic.config.DomainService;
import com.acme.clinic.repo.OwnerRepository;
import org.springframework.beans.factory.annotation.Autowired;

@DomainService
public class AuditLog {

    @Autowired
    private OwnerRepository owners;

    private OwnerService notInjected;

    @Autowired
    void setService(OwnerService service) {
        this.notInjected = service;
    }
}
