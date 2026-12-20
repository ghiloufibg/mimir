package dev.ghiloufi.mimir.protocol.event;

import java.util.List;

/** A composite event packet: events that occurred together under one suspend policy. */
public record EventBatch(SuspendPolicy suspendPolicy, List<Event> events) {

  public EventBatch {
    events = List.copyOf(events);
  }
}
