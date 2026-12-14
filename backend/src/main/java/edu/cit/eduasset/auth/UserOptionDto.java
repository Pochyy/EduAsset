package edu.cit.eduasset.auth;

/** One choice in a user picker: only what the picker shows, never the email or other details. */
public record UserOptionDto(String id, String name) {}
