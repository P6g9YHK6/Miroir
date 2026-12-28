package com.miroir.core;

import java.util.Set;

/** Addresses apps open by themselves (players, printers, home automation), without the page. */
public interface DirectLinks extends Target {
    /** The paths an app may open directly. */
    Set<String> links();
}
