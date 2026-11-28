package edu.cit.eduasset.auth;

import edu.cit.eduasset.common.enums.Role;

public record UserDto(String id, String name, Role role, String portal) {}
