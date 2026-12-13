package dev.starworld.api.event;

import dev.starworld.society.SocietyState.View;
import org.bukkit.event.*;

/** Population and service notification after the existing city settlement commits. */
public final class CitySocietyEvent extends Event {
  private static final HandlerList HANDLERS = new HandlerList();
  private final View society;

  public CitySocietyEvent(View society) {
    this.society = java.util.Objects.requireNonNull(society);
  }

  public View society() {
    return society;
  }

  @Override
  public HandlerList getHandlers() {
    return HANDLERS;
  }

  public static HandlerList getHandlerList() {
    return HANDLERS;
  }
}
