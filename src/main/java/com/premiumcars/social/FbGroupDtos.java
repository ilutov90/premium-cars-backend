package com.premiumcars.social;

import java.time.Instant;

/** Request and response shapes of the Facebook groups list. */
public final class FbGroupDtos {

    private FbGroupDtos() {
    }

    public record FbGroupRequest(String name, String url, String note, Boolean active, Integer sortOrder) {
    }

    /** {@code shares} = how many cars were shared in the group. */
    public record FbGroup(long id, String name, String url, String note, boolean active, int sortOrder, int shares) {
    }

    public record FbGroupShare(long groupId, String name, String url, String note, Instant sharedAt, String sharedBy) {
    }
}
