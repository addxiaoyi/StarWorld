package dev.starworld.integration;

import dev.starworld.domain.WorldState.Site;
import java.util.*;

/** Detached public Core contracts. Implementations run only on Paper's main thread. */
public interface MilitarySupplyPort {
    enum Kind { ARMY, SIEGE }
    enum Outcome { DELIVERED, CANCELLED }
    record Target(Kind kind, UUID id, UUID nation, long createdAt, Site position, int stock, int capacity, String state) {
        public Target {
            Objects.requireNonNull(kind); Objects.requireNonNull(id); Objects.requireNonNull(nation); site(position);
            if (createdAt < 0 || capacity != 100 || stock < 0 || stock > capacity || state == null || state.length() > 64)
                throw new IllegalArgumentException("Invalid military target");
        }
    }
    record Request(String transactionId, UUID actor, UUID nation, UUID sourceCity, UUID depotCity,
                   Kind kind, UUID targetId, long targetCreatedAt, Site destination, int units, String description) {
        public Request {
            if (transactionId == null || !transactionId.matches("[a-zA-Z0-9:_-]{1,160}")) throw new IllegalArgumentException("Invalid supply id");
            Objects.requireNonNull(actor); Objects.requireNonNull(nation); Objects.requireNonNull(sourceCity);
            Objects.requireNonNull(depotCity); Objects.requireNonNull(kind); Objects.requireNonNull(targetId); site(destination);
            if (targetCreatedAt < 0 || units < 1 || units > 100 || description == null || description.isBlank() || description.length() > 200)
                throw new IllegalArgumentException("Invalid physical supply request");
        }
    }
    record Receipt(Request request, Outcome outcome, int before, int after, long committedAt) {
        public Receipt {
            Objects.requireNonNull(request); Objects.requireNonNull(outcome);
            if (committedAt < request.targetCreatedAt() || before < 0 || after > 100
                    || outcome == Outcome.DELIVERED && after - before != request.units()
                    || outcome == Outcome.CANCELLED && (before != 0 || after != 0)) throw new IllegalArgumentException("Invalid physical supply receipt");
        }
    }
    record Wall(UUID id, UUID nation, Site position, int health, int maximumHealth, boolean underSiege) {
        public Wall {
            Objects.requireNonNull(id); Objects.requireNonNull(nation); site(position);
            if (health < 0 || maximumHealth < 1 || health > maximumHealth) throw new IllegalArgumentException("Invalid siege wall");
        }
    }
    record SiegeContext(Target unit, boolean deployed, Optional<Wall> wall) {
        public SiegeContext { Objects.requireNonNull(unit); Objects.requireNonNull(wall); if (unit.kind()!=Kind.SIEGE) throw new IllegalArgumentException("Expected siege unit"); }
    }
    record Point(UUID worldId, String worldName, double x, double y, double z) {
        public Point {
            Objects.requireNonNull(worldId);
            if (worldName == null || worldName.isBlank() || worldName.length() > 128
                    || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                    || Math.abs(x)>30_000_000 || Math.abs(y)>30_000_000 || Math.abs(z)>30_000_000) throw new IllegalArgumentException("Invalid battlefield point");
        }
        public Site block() { return new Site(worldId,worldName,(int)Math.floor(x),(int)Math.floor(y),(int)Math.floor(z)); }
    }
    record Line(int schema, UUID lineId, UUID warId, UUID battlefieldId, long capturedAt, Point start, Point end,
                int capacity, int stock, double efficiency, String lineStatus, boolean disrupted,
                Point battlefieldCenter, int battlefieldRadius, UUID controller, boolean combatAllowed,
                Set<UUID> attackers, Set<UUID> defenders) {
        public Line {
            Objects.requireNonNull(lineId); Objects.requireNonNull(warId); Objects.requireNonNull(battlefieldId);
            Objects.requireNonNull(start); Objects.requireNonNull(end); Objects.requireNonNull(battlefieldCenter);
            if (schema!=1 || capturedAt<0 || capacity<0 || stock<0 || stock>capacity || !Double.isFinite(efficiency)
                    || efficiency<0 || efficiency>1 || lineStatus==null || lineStatus.length()>64 || battlefieldRadius<0
                    || attackers.isEmpty() || defenders.isEmpty() || attackers.size()>64 || defenders.size()>64
                    || !Collections.disjoint(attackers,defenders)) throw new IllegalArgumentException("Invalid battlefield supply snapshot");
            attackers=Set.copyOf(attackers); defenders=Set.copyOf(defenders);
        }
    }
    Optional<Target> target(Kind kind, UUID id);
    Optional<SiegeContext> siegeContext(UUID id);
    Optional<Line> line(UUID id);
    Optional<Receipt> receipt(Kind kind, String id);
    Receipt deliver(Request request);
    Receipt cancel(Request request);
    String status();

    private static void site(Site site) {
        Objects.requireNonNull(site); Objects.requireNonNull(site.worldId());
        if (site.worldName()==null || site.worldName().isBlank() || site.worldName().length()>128
                || Math.abs((long)site.x())>30_000_000 || Math.abs((long)site.y())>30_000_000 || Math.abs((long)site.z())>30_000_000)
            throw new IllegalArgumentException("Invalid military position");
    }
}
