package com.acme.clinic.service;

import com.acme.clinic.domain.Owner;
import com.acme.clinic.repo.OwnerRepository;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class OwnerServiceImpl implements OwnerService {

    private static final int PAGE = 20;

    private final OwnerRepository repository;
    private final Clock clock;
    private int counter;

    public List<Owner> findAll() {
        return repository.findAll();
    }

    public Owner find(long id) {
        return repository.findById(id).orElseThrow();
    }

    public Owner save(Owner owner) {
        return repository.save(owner);
    }
}
