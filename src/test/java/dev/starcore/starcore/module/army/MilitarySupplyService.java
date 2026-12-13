package dev.starcore.starcore.module.army;
import dev.starcore.starcore.module.nation.model.NationId;
import java.util.*;
/** Test-only shape of the candidate's public interface, including its package-private implementors. */
public interface MilitarySupplyService {
    enum Kind { ARMY,SIEGE }
    enum Outcome { DELIVERED,CANCELLED }
    record Position(UUID worldId,String worldName,int x,int y,int z){}
    record Target(Kind kind,UUID id,NationId nation,long createdAt,Position position,int stock,int capacity,String state){}
    record Request(String transactionId,UUID actor,NationId nation,UUID sourceCity,UUID depotCity,Kind kind,UUID targetId,long targetCreatedAt,Position destination,int units,String description){}
    record Receipt(Request request,Outcome outcome,int before,int after,long committedAt){}
    record Wall(UUID id,NationId nation,Position position,int health,int maximumHealth,boolean underSiege){}
    record SiegeContext(Target unit,boolean deployed,Optional<Wall> wall){}
    Optional<Target> target(Kind kind,UUID id);
    Optional<SiegeContext> siegeContext(UUID id);
    Receipt deliver(Request request);
    Receipt cancel(Request request);
    Optional<Receipt> receipt(Kind kind,String id);
}
