package com.acme.clinic.web;

import com.acme.clinic.service.OwnerService;
import com.acme.clinic.domain.Owner;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.annotation.RequestMethod;
import org.vendor.Paths;
import jakarta.validation.Valid;
import java.util.List;

@RestController
@RequestMapping(OwnerController.BASE)
public class OwnerController {

    static final String BASE = "/api/" + "owners";

    private final OwnerService owners;

    public OwnerController(OwnerService owners) {
        this.owners = owners;
    }

    @GetMapping
    public List<Owner> list() {
        return owners.findAll();
    }

    @GetMapping("/{id}")
    public Owner get(@PathVariable long id) {
        return owners.find(id);
    }

    @PostMapping(consumes = "application/json")
    public Owner create(@Valid @RequestBody Owner owner) {
        return owners.save(owner);
    }

    @RequestMapping(value = {"/{id}", "/{id}/"}, method = {RequestMethod.PUT, RequestMethod.PATCH})
    public Owner update(@PathVariable("id") long id, @RequestBody Owner owner) {
        return owners.save(owner);
    }

    @DeleteMapping(Paths.REMOVE)
    public void remove(@RequestParam(required = false) String reason) {
    }

    public void notAHandler() {
    }
}
