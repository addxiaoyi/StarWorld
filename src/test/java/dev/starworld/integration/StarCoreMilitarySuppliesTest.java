package dev.starworld.integration;

import dev.starcore.starcore.api.StarCoreApi;
import dev.starcore.starcore.module.army.MilitarySupplyService;
import dev.starcore.starcore.module.army.MilitarySupplyService.*;
import dev.starcore.starcore.module.nation.model.NationId;
import dev.starcore.starcore.war.*;
import java.util.*;
import org.bukkit.Server;
import org.bukkit.plugin.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class StarCoreMilitarySuppliesTest {
    final UUID nation=UUID.randomUUID(),actor=UUID.randomUUID(),source=UUID.randomUUID(),depot=UUID.randomUUID(),targetId=UUID.randomUUID(),world=UUID.randomUUID(),lineId=UUID.randomUUID(),enemy=UUID.randomUUID();
    final Position position=new Position(world,"world",32,65,0);
    final Request request=new Request("military:test",actor,NationId.of(nation),source,depot,Kind.ARMY,targetId,1,position,10,"physical supplies");
    MilitarySupplyService service;BattlefieldService fields;StarCoreApi api;Server server;StarCoreMilitarySupplies port;
    @BeforeEach void setup(){
        JavaPlugin owner=mock(JavaPlugin.class);server=mock(Server.class);PluginManager plugins=mock(PluginManager.class);ServicesManager services=mock(ServicesManager.class);api=mock(StarCoreApi.class);Plugin core=mock(Plugin.class);service=mock(MilitarySupplyService.class);fields=mock(BattlefieldService.class);
        when(owner.getServer()).thenReturn(server);when(server.isPrimaryThread()).thenReturn(true);when(server.getPluginManager()).thenReturn(plugins);when(server.getServicesManager()).thenReturn(services);when(plugins.getPlugin("StarCore")).thenReturn(core);when(core.isEnabled()).thenReturn(true);when(services.load(StarCoreApi.class)).thenReturn(api);when(api.service(MilitarySupplyService.class)).thenReturn(Optional.of(service));when(api.service(BattlefieldService.class)).thenReturn(Optional.of(fields));port=new StarCoreMilitarySupplies(owner);
    }
    private MilitarySupplyPort.Request local(){return new MilitarySupplyPort.Request(request.transactionId(),actor,nation,source,depot,MilitarySupplyPort.Kind.ARMY,targetId,1,new dev.starworld.domain.WorldState.Site(world,"world",32,65,0),10,"physical supplies");}
    @Test void completeRequestAndBothTerminalOutcomesRequireMatchingDurableReceipts(){
        for(Outcome outcome:Outcome.values()){
            Receipt receipt=new Receipt(request,outcome,outcome==Outcome.DELIVERED?40:0,outcome==Outcome.DELIVERED?50:0,2);
            when(service.deliver(request)).thenReturn(receipt);when(service.cancel(request)).thenReturn(receipt);when(service.receipt(Kind.ARMY,request.transactionId())).thenReturn(Optional.of(receipt));
            assertEquals(outcome.name(),port.deliver(local()).outcome().name());assertEquals(outcome.name(),port.cancel(local()).outcome().name());assertEquals(local(),port.receipt(MilitarySupplyPort.Kind.ARMY,request.transactionId()).orElseThrow().request());
        }
        verify(service,times(2)).deliver(request);verify(service,times(2)).cancel(request);
    }
    @Test void missingConflictingAndMalformedAcknowledgementsNeverConfirm(){
        Receipt receipt=new Receipt(request,Outcome.DELIVERED,40,50,2);when(service.deliver(request)).thenReturn(receipt);
        assertThrows(IllegalArgumentException.class,()->port.deliver(local()));
        Request conflict=new Request(request.transactionId(),actor,NationId.of(nation),source,depot,Kind.ARMY,targetId,1,position,11,"physical supplies");
        when(service.receipt(Kind.ARMY,request.transactionId())).thenReturn(Optional.of(new Receipt(conflict,Outcome.DELIVERED,40,51,2)));
        assertThrows(IllegalArgumentException.class,()->port.deliver(local()));
        when(service.receipt(Kind.ARMY,request.transactionId())).thenReturn(Optional.of(new Receipt(request,Outcome.DELIVERED,40,49,2)));
        assertThrows(IllegalArgumentException.class,()->port.receipt(MilitarySupplyPort.Kind.ARMY,request.transactionId()));
        when(service.deliver(request)).thenThrow(new IllegalStateException("lost acknowledgement"));assertTrue(assertThrows(IllegalArgumentException.class,()->port.deliver(local())).getMessage().contains("lost acknowledgement"));
    }
    @Test void targetAndSiegeWallCaptureOnlyPublicDetachedValues(){
        Target target=new Target(Kind.SIEGE,targetId,NationId.of(nation),1,position,30,100,"DEPLOYED");UUID wallId=UUID.randomUUID();Wall wall=new Wall(wallId,NationId.of(enemy),position,80,100,true);
        when(service.target(Kind.SIEGE,targetId)).thenReturn(Optional.of(target));when(service.siegeContext(targetId)).thenReturn(Optional.of(new SiegeContext(target,true,Optional.of(wall))));
        var observed=port.siegeContext(targetId).orElseThrow();assertEquals(port.target(MilitarySupplyPort.Kind.SIEGE,targetId).orElseThrow(),observed.unit());assertEquals(enemy,observed.wall().orElseThrow().nation());assertTrue(observed.deployed());
    }
    @Test void battlefieldCaptureIncludesDetachedBoundedAlliesAndRejectsNonfiniteSites(){
        var point=new SupplyContextSnapshot.Site(world,"world",32.5,65,0.5);Set<NationId> attackers=new HashSet<>(Set.of(NationId.of(nation)));
        var line=new SupplyContextSnapshot(1,lineId,UUID.randomUUID(),UUID.randomUUID(),10,point,point,100,50,0.5,"ACTIVE",false,point,64,NationId.of(nation),true,attackers,Set.of(NationId.of(enemy)));
        when(fields.supplyContext(lineId)).thenReturn(Optional.of(line));var captured=port.line(lineId).orElseThrow();attackers.clear();assertEquals(Set.of(nation),captured.attackers());assertThrows(UnsupportedOperationException.class,()->captured.defenders().clear());
        var bad=new SupplyContextSnapshot(1,lineId,line.warId(),line.battlefieldId(),10,new SupplyContextSnapshot.Site(world,"world",Double.NaN,65,0),point,100,50,1,"ACTIVE",false,point,64,NationId.of(nation),true,Set.of(NationId.of(nation)),line.defenders());
        when(fields.supplyContext(lineId)).thenReturn(Optional.of(bad));assertThrows(IllegalArgumentException.class,()->port.line(lineId));
    }
    @Test void mainThreadAndLiveServiceAreRequired(){
        when(server.isPrimaryThread()).thenReturn(false);assertThrows(IllegalArgumentException.class,()->port.deliver(local()));assertThrows(IllegalArgumentException.class,()->port.line(lineId));verifyNoInteractions(service,fields);
        when(server.isPrimaryThread()).thenReturn(true);when(api.service(MilitarySupplyService.class)).thenReturn(Optional.empty());assertTrue(port.status().contains("等待"));assertThrows(IllegalArgumentException.class,()->port.cancel(local()));
    }
}
