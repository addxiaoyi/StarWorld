package dev.starworld.military;

import dev.starworld.domain.WorldState.Site;
import dev.starworld.integration.MilitarySupplyPort.*;
import dev.starworld.military.MilitaryState.*;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class MilitaryStateTest {
    @TempDir Path directory;
    @Test void siegeSupplyRequiresTheFrozenEnemyWallAndADeployedMatchingUnit()throws Exception {
        try(var r=new MilitaryServiceTest.Rig(directory.resolve("siege.db"))){
            UUID wallId=UUID.randomUUID();Terms t=new Terms(r.actor,r.nation,r.source.cityId(),r.depot.cityId(),r.route,r.fingerprint,Kind.SIEGE,r.target,1,r.end,r.line,r.war,r.field,r.start,r.end,wallId,10,2,3,Map.of("minecraft:arrow",20L,"minecraft:iron_ingot",10L));
            Target target=new Target(Kind.SIEGE,r.target,r.nation,1,r.end,40,100,"DEPLOYED");Wall wall=new Wall(wallId,r.enemy,r.end,80,100,true);Evidence base=r.evidence(0);
            Evidence good=new Evidence(base.route(),true,Optional.of(target),base.line(),Optional.of(new SiegeContext(target,true,Optional.of(wall))),"");assertTrue(MilitaryState.limitation(t,good,true).isEmpty());
            for(SiegeContext invalid:List.of(new SiegeContext(target,false,Optional.of(wall)),new SiegeContext(target,true,Optional.empty()),new SiegeContext(target,true,Optional.of(new Wall(UUID.randomUUID(),r.enemy,r.end,80,100,true))),new SiegeContext(target,true,Optional.of(new Wall(wallId,r.nation,r.end,80,100,true))),new SiegeContext(target,true,Optional.of(new Wall(wallId,r.enemy,new Site(UUID.randomUUID(),"world",32,65,0),80,100,true))))){
                Evidence e=new Evidence(base.route(),true,Optional.of(target),base.line(),Optional.of(invalid),"");assertTrue(MilitaryState.limitation(t,e,true).orElseThrow().contains("围城"));
            }
            assertEquals(t,MilitaryCodec.decode(MilitaryCodec.encode(t)));
        }
    }
    @Test void recreatedTargetDifferentLineOrMovedWarEndpointCannotReusePlan()throws Exception {
        try(var r=new MilitaryServiceTest.Rig(directory.resolve("identity.db"))){
            Evidence good=r.evidence(0);Target target=new Target(Kind.ARMY,r.target,r.nation,2,r.end,40,100,"IDLE");assertTrue(MilitaryState.limitation(r.terms,new Evidence(good.route(),true,Optional.of(target),good.line(),good.siege(),""),true).isPresent());
            Line old=good.line().orElseThrow();for(UUID line:List.of(UUID.randomUUID(),old.lineId())){
                Point end=line.equals(old.lineId())?new Point(r.world,"world",31.5,65,0.5):old.end();Line changed=new Line(1,line,old.warId(),old.battlefieldId(),0,old.start(),end,100,50,1,"ACTIVE",false,old.battlefieldCenter(),64,r.nation,true,old.attackers(),old.defenders());
                assertTrue(MilitaryState.limitation(r.terms,new Evidence(good.route(),true,good.target(),Optional.of(changed),good.siege(),""),true).orElseThrow().contains("端点"));
            }
        }
    }
}
