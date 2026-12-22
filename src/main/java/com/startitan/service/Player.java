package com.startitan.service;

/**
 * Who a connected player is.
 *
 * @param key  unique and stable for the session or account; decides which seat a player gets
 * @param name shown to people; not necessarily unique
 */
public record Player(String key, String name) {
}
