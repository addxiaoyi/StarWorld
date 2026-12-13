package dev.starcore.starcore.war;
import dev.starcore.starcore.module.nation.model.NationId;
import java.util.*;
/** Public candidate contract shape only. */
public record SupplyContextSnapshot(int schema,UUID lineId,UUID warId,UUID battlefieldId,long capturedAt,
    Site start,Site end,int capacity,int stock,double efficiency,String lineStatus,boolean disrupted,
    Site battlefieldCenter,int battlefieldRadius,NationId controller,boolean combatAllowed,Set<NationId> attackers,Set<NationId> defenders) {
    public record Site(UUID worldId,String worldName,double x,double y,double z){}
}
