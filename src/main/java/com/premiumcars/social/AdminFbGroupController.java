package com.premiumcars.social;

import java.security.Principal;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.premiumcars.social.FbGroupDtos.FbGroup;
import com.premiumcars.social.FbGroupDtos.FbGroupRequest;
import com.premiumcars.social.FbGroupDtos.FbGroupShare;

/** Facebook groups the admins share cars in by hand (admin only). */
@RestController
@RequestMapping("/api/admin")
public class AdminFbGroupController {

    private final FbGroupService service;

    public AdminFbGroupController(FbGroupService service) {
        this.service = service;
    }

    @GetMapping("/fb-groups")
    public List<FbGroup> groups() {
        return service.groups();
    }

    @PostMapping("/fb-groups")
    @ResponseStatus(HttpStatus.CREATED)
    public FbGroup create(@RequestBody FbGroupRequest request) {
        return service.create(request);
    }

    @PutMapping("/fb-groups/{id}")
    public FbGroup update(@PathVariable long id, @RequestBody FbGroupRequest request) {
        return service.update(id, request);
    }

    @DeleteMapping("/fb-groups/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable long id) {
        service.delete(id);
    }

    @GetMapping("/cars/{carId}/fb-group-shares")
    public List<FbGroupShare> shares(@PathVariable long carId) {
        return service.shares(carId);
    }

    @PutMapping("/cars/{carId}/fb-group-shares/{groupId}")
    public FbGroupShare markShared(@PathVariable long carId, @PathVariable long groupId, Principal principal) {
        return service.markShared(carId, groupId, principal == null ? null : principal.getName());
    }

    @DeleteMapping("/cars/{carId}/fb-group-shares/{groupId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unmark(@PathVariable long carId, @PathVariable long groupId) {
        service.unmark(carId, groupId);
    }
}
