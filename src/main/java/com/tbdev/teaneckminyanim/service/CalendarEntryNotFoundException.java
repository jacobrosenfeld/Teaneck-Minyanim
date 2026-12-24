package com.tbdev.teaneckminyanim.service;

/** The imported calendar entry does not exist, or it belongs to a different shul. */
public class CalendarEntryNotFoundException extends RuntimeException {
    public CalendarEntryNotFoundException(String message) {
        super(message);
    }
}
