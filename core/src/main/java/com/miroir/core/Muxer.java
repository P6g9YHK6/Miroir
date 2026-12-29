package com.miroir.core;

import java.util.List;

/** A container a {@link Push} target sends out, on no path of the phone's, such as FLV for RTMP. */
public interface Muxer extends Module {
    /** Where it goes, for the map, such as "rtmp://…". */
    String route();

    /** The codecs it carries. */
    List<String> carries();
}
