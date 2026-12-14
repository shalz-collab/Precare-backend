package com.precare.security;

import com.precare.common.ApiException;
import com.precare.common.Role;

/** The authenticated caller, available in controllers via {@code @AuthenticationPrincipal}. */
public record CurrentUser(Long id, String publicId, String email, String fullName, Role role) {

    public boolean isClinical() {
        return role.isClinical();
    }

    /** Patients may only touch their own records; clinical roles may access any patient. */
    public void assertCanAccess(Long targetUserId) {
        if (isClinical()) {
            return;
        }
        if (!id.equals(targetUserId)) {
            throw ApiException.forbidden("Cannot access another user's records");
        }
    }
}
