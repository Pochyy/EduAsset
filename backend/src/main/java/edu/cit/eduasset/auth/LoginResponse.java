package edu.cit.eduasset.auth;

public record LoginResponse(String token, UserDto user) {}
