package com.premiumcars.social;

import java.util.List;

import org.springframework.stereotype.Service;

import com.premiumcars.common.BadRequestException;
import com.premiumcars.common.NotFoundException;
import com.premiumcars.social.FbGroupDtos.FbGroup;
import com.premiumcars.social.FbGroupDtos.FbGroupRequest;
import com.premiumcars.social.FbGroupDtos.FbGroupShare;

/** The admins' list of Facebook groups and the record of cars shared there by hand (Facebook has no API for it). */
@Service
public class FbGroupService {

    static final int MAX_NAME = 150;
    static final int MAX_NOTE = 500;

    private final FbGroupRepository repository;

    public FbGroupService(FbGroupRepository repository) {
        this.repository = repository;
    }

    public List<FbGroup> groups() {
        return repository.findAll();
    }

    public FbGroup create(FbGroupRequest request) {
        Checked c = check(request, null);
        long id = repository.insert(c.name, c.url, c.note, c.active, c.sortOrder);
        return get(id);
    }

    public FbGroup update(long id, FbGroupRequest request) {
        get(id);
        Checked c = check(request, id);
        repository.update(id, c.name, c.url, c.note, c.active, c.sortOrder);
        return get(id);
    }

    public void delete(long id) {
        if (!repository.delete(id)) {
            throw new NotFoundException("Facebook group " + id + " not found");
        }
    }

    public List<FbGroupShare> shares(long carId) {
        requireCar(carId);
        return repository.sharesOfCar(carId);
    }

    public FbGroupShare markShared(long carId, long groupId, String by) {
        requireCar(carId);
        get(groupId);
        repository.markShared(carId, groupId, by);
        return share(carId, groupId);
    }

    public void unmark(long carId, long groupId) {
        requireCar(carId);
        get(groupId);
        repository.unmark(carId, groupId);
    }

    private FbGroup get(long id) {
        return repository.findById(id).orElseThrow(() -> new NotFoundException("Facebook group " + id + " not found"));
    }

    private FbGroupShare share(long carId, long groupId) {
        return repository.shareOf(carId, groupId)
                .orElseThrow(() -> new NotFoundException("Facebook group " + groupId + " not found"));
    }

    private void requireCar(long carId) {
        if (!repository.carExists(carId)) {
            throw new NotFoundException("Car " + carId + " not found");
        }
    }

    private record Checked(String name, String url, String note, boolean active, int sortOrder) {
    }

    private Checked check(FbGroupRequest r, Long selfId) {
        if (r == null) {
            throw new BadRequestException("The request is empty");
        }
        String name = r.name() == null ? "" : r.name().trim();
        if (name.isEmpty() || name.length() > MAX_NAME) {
            throw new BadRequestException("The name must be 1 to " + MAX_NAME + " characters");
        }
        String url = FbGroupUrl.normalise(r.url());
        String note = r.note() == null || r.note().isBlank() ? null : r.note().trim();
        if (note != null && note.length() > MAX_NOTE) {
            throw new BadRequestException("The note is at most " + MAX_NOTE + " characters");
        }
        repository.findIdByUrl(url).filter(other -> !other.equals(selfId)).ifPresent(other -> {
            throw new BadRequestException("This group is already in the list");
        });
        return new Checked(name, url, note, r.active() == null || r.active(),
                r.sortOrder() == null ? 0 : r.sortOrder());
    }
}
