package com.tbdev.teaneckminyanim.service;

import java.util.List;

/** A location cannot be deleted because minyanim of the shul still use it. */
public class LocationInUseException extends RuntimeException {
    private final List<InUseMinyan> minyanim;

    public LocationInUseException(List<InUseMinyan> minyanim) {
        super("This location is used by " + minyanim.size() + (minyanim.size() == 1 ? " minyan" : " minyanim")
                + ". Move or delete them first.");
        this.minyanim = List.copyOf(minyanim);
    }

    public List<InUseMinyan> getMinyanim() {
        return minyanim;
    }

    /** A minyan that uses the location: its id, its type and a short label for display. */
    public record InUseMinyan(String id, String type, String display) {
    }
}
