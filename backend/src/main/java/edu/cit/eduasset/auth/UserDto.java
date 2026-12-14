package edu.cit.eduasset.auth;

import edu.cit.eduasset.common.enums.Role;

/**
 * The signed-in user (API-CONTRACT §4).
 *
 * @param labId the user's lab for {@code LAB_ASSISTANT} / {@code LAB_MANAGER}, otherwise null. The
 *     portal scopes every lab screen to it, so the client must not have to look it up elsewhere.
 */
public record UserDto(String id, String name, Role role, String portal, String labId) {}
