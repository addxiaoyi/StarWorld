package dev.starworld.military;

import dev.starworld.domain.WorldState.*;
import dev.starworld.integration.MilitarySupplyPort.*;
import dev.starworld.logistics.*;
import dev.starworld.logistics.LogisticsState.*;
import dev.starworld.military.MilitaryState.*;
import dev.starworld.persistence.WorldStore;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class MilitaryServiceTest {
    @TempDir Path directory;
    static final String BREAD="minecraft:bread",PLANKS="minecraft:oak_planks";
    static final class Rig implements AutoCloseable {
        final Path path; WorldStore store;LogisticsService logistics;MilitaryService service;
        final UUID actor=UUID.randomUUID(),nation=UUID.randomUUID(),enemy=UUID.randomUUID(),world=UUID.randomUUID(),target=UUID.randomUUID(),route=UUID.randomUUID(),line=UUID.randomUUID(),war=UUID.randomUUID(),field=UUID.randomUUID();
        final CoreCity source=new CoreCity(UUID.randomUUID(),nation,"粮城","本国",1,"test"),depot=new CoreCity(UUID.randomUUID(),nation,"前线","本国",1,"test");
        final Site start=new Site(world,"world",0,65,0),end=new Site(world,"world",32,65,0);
        List<Node> nodes;Terms terms;int stock=40;
        boolean founder=true,road=true,combat=true,disrupted=false,control=true,owned=true,alive=true;String fingerprint;
        Rig(Path path)throws Exception {
            this.path=path;open();for(CoreCity city:List.of(source,depot)){store.ensureCity(city);store.stock(city.cityId(),BREAD,1000);store.stock(city.cityId(),PLANKS,1000);store.stock(city.cityId(),"minecraft:iron_ingot",1000);store.stock(city.cityId(),"minecraft:arrow",1000);}
            List<Node> created=new ArrayList<>();for(CoreCity city:List.of(source,depot)){Site position=city==source?new Site(world,"world",0,64,0):new Site(world,"world",32,64,0);var auth=new AuthoritySnapshot(actor,0,Map.of(source.cityId(),nation,depot.cityId(),nation),Set.of(city.cityId()),Set.of(position.anchorKey()),Set.of(),Set.of(TradePair.of(source.cityId(),depot.cityId())));created.add(logistics.registerNode(UUID.randomUUID(),city.cityId(),NodeType.ROAD,position,"plains",auth));}nodes=List.copyOf(created);
            logistics.createRoute(route,source.cityId(),depot.cityId(),nodes.stream().map(Node::id).toList(),Mode.LAND,auth(0));
            Route r=logistics.route(route).orElseThrow();Map<UUID,Node> index=new HashMap<>();nodes.forEach(n->index.put(n.id(),n));fingerprint=Corridor.plan(r,index).fingerprint();logistics.bindCorridor(route,auth(0));
            terms=new Terms(actor,nation,source.cityId(),depot.cityId(),route,fingerprint,Kind.ARMY,target,1,end,line,war,field,start,end,null,10,2,3,Map.of(BREAD,10L));
        }
        void open()throws Exception {store=new WorldStore(path,2000);logistics=new LogisticsService(store,LogisticsDefinitions.defaults());service=new MilitaryService(store,logistics,MilitaryDefinitions.defaults());}
        void restart()throws Exception {store.close();open();}
        AuthoritySnapshot auth(long period) {
            Map<UUID,UUID> owners=new HashMap<>();owners.put(source.cityId(),owned?nation:enemy);owners.put(depot.cityId(),nation);
            Set<UUID> ids=nodes==null?Set.of():new HashSet<>(nodes.stream().map(Node::id).toList());Map<UUID,Corridor.Proof> proof=fingerprint==null?Map.of():Map.of(route,new Corridor.Proof(route,fingerprint,road,road?33:0,road?132:0,road?"test road":"road broken"));
            return new AuthoritySnapshot(actor,period,owners,Set.of(source.cityId(),depot.cityId()),Set.of(start.anchorKey(),end.anchorKey()),ids,Set.of(TradePair.of(source.cityId(),depot.cityId())),proof);
        }
        Evidence evidence(long period) {
            Target t=new Target(Kind.ARMY,target,nation,1,end,stock,100,"IDLE");Point a=point(start),b=point(end);
            Line context=new Line(1,line,war,field,period,a,b,100,50,1,"ACTIVE",disrupted,b,64,control?nation:enemy,combat,Set.of(nation),Set.of(enemy));
            return new Evidence(auth(period),founder,alive?Optional.of(t):Optional.empty(),Optional.of(context),Optional.empty(),"");
        }
        Plan draft()throws Exception {return service.draft(UUID.randomUUID(),terms,evidence(0));}
        Plan confirmed()throws Exception {Plan p=draft();return service.confirm(p.id(),actor,evidence(0));}
        List<Dispatch> tick(long period,long now)throws Exception {Work work=service.due(period,now);Map<UUID,Evidence> captures=new HashMap<>();work.plans().forEach(p->captures.put(p.id(),evidence(period)));work.batches().forEach(b->captures.put(b.planId(),evidence(period)));return service.advance(work,captures,now);}
        Batch only(Plan p)throws Exception {return service.batches(p.id()).getFirst();}
        long bread()throws Exception {return store.stock(source.cityId()).get(BREAD);}
        Receipt delivered(Dispatch dispatch) {return new Receipt(dispatch.batch().request(),Outcome.DELIVERED,stock,stock+dispatch.batch().terms().units(),1000);}
        public void close()throws Exception {store.close();}
        static Point point(Site p) {return new Point(p.worldId(),p.worldName(),p.x()+0.5,p.y(),p.z()+0.5);}
    }
    private Rig rig()throws Exception {return new Rig(directory.resolve(UUID.randomUUID()+".db"));}

    @Test void draftNeedsExplicitConfirmationAndFreezesFiniteBudgetAcrossRestart()throws Exception {
        try(Rig r=rig()){
            Plan p=r.draft();assertEquals(Map.of(BREAD,30L),p.terms().maximumCost());r.tick(0,0);assertEquals(1000,r.bread());assertTrue(r.service.batches(p.id()).isEmpty());
            r.service.confirm(p.id(),r.actor,r.evidence(0));r.tick(0,0);assertEquals(990,r.bread());assertEquals("TRANSIT",r.only(p).state());
            r.restart();r.service.confirm(p.id(),r.actor,r.evidence(0));r.tick(0,1);assertEquals(990,r.bread());assertEquals(1,r.service.batches(p.id()).size());
            assertThrows(SQLException.class,()->r.service.confirm(p.id(),UUID.randomUUID(),r.evidence(0)));
            assertEquals(p.terms(),r.service.plan(p.id()).orElseThrow().terms());
        }
    }
    @Test void recurringSupplyHasNoOfflineCatchupAndStopsAtConfirmedMaximum()throws Exception {
        try(Rig r=rig()){
            Plan p=r.confirmed();r.tick(100,0);assertEquals(990,r.bread());assertEquals(0,r.only(p).progress());
            Dispatch first=r.tick(101,10).getFirst();Receipt receipt=r.delivered(first);r.service.finish(first,new Result(receipt,""),11);assertEquals(1000,r.store.stock(r.depot.cityId()).get(BREAD));
            r.tick(500,20);assertEquals(980,r.bread());assertEquals(2,r.service.plan(p.id()).orElseThrow().emitted());
            Dispatch second=r.tick(501,30).getFirst();r.service.finish(second,new Result(r.delivered(second),""),31);
            r.tick(502,40);assertEquals(970,r.bread());Dispatch third=r.tick(503,50).getFirst();r.service.finish(third,new Result(r.delivered(third),""),51);
            r.tick(10000,10000);assertEquals(970,r.bread());assertEquals("COMPLETED",r.service.plan(p.id()).orElseThrow().state());assertEquals(3,r.service.batches(p.id()).size());
        }
    }
    @Test void lostAckReconcilesSameIdentityAfterWarEndsWithoutDoubleDebitOrCredit()throws Exception {
        try(Rig r=rig()){
            Plan p=r.confirmed();r.tick(0,0);Dispatch first=r.tick(1,1).getFirst();Receipt committed=r.delivered(first);r.stock+=10;
            r.restart();r.combat=false;r.founder=false;r.alive=false;
            Dispatch retry=r.tick(20,30002).getFirst();assertEquals(first.batch().request(),retry.batch().request());assertNotEquals(first.lease(),retry.lease());
            assertFalse(r.service.finish(first,new Result(committed,""),30003));assertTrue(r.service.finish(retry,new Result(committed,""),30004));
            r.tick(21,30005);assertEquals(990,r.bread());assertEquals("DELIVERED",r.only(p).state());assertEquals(1,r.service.plan(p.id()).orElseThrow().emitted());
        }
    }
    @Test void cancellationWaitsForCoreTerminalResultAndOriginalWarehouseCapacity()throws Exception {
        try(Rig r=rig()){
            Plan p=r.confirmed();r.tick(0,0);Dispatch uncertain=r.tick(1,1).getFirst();r.service.finish(uncertain,new Result(null,"lost acknowledgement"),2);
            r.service.cancel(p.id(),r.actor,r.evidence(1));Dispatch cancel=r.tick(1,3).getFirst();assertTrue(cancel.batch().cancelRequested());assertEquals(990,r.bread());
            Receipt stopped=new Receipt(cancel.batch().request(),Outcome.CANCELLED,0,0,1000);r.service.finish(cancel,new Result(stopped,""),4);
            r.store.stock(r.source.cityId(),BREAD,2000);r.tick(2,5);assertEquals("RETURN_PENDING",r.only(p).state());assertEquals(2000,r.bread());
            r.store.stock(r.source.cityId(),BREAD,990);r.owned=false;r.tick(3,6);assertEquals(990,r.bread());
            r.owned=true;r.tick(4,7);assertEquals(1000,r.bread());assertEquals("CANCELLED",r.only(p).state());assertEquals("CANCELLED",r.service.plan(p.id()).orElseThrow().state());
            r.restart();r.tick(100,100);assertEquals(1000,r.bread());
        }
    }
    @Test void cancellationRacingSuccessfulDeliveryDoesNotReturnConsumedGoods()throws Exception {
        try(Rig r=rig()){
            Plan p=r.confirmed();r.tick(0,0);Dispatch sent=r.tick(1,1).getFirst();r.service.cancel(p.id(),r.actor,r.evidence(1));
            r.service.finish(sent,new Result(r.delivered(sent),""),2);r.tick(2,3);assertEquals(990,r.bread());assertEquals("CANCELLED",r.service.plan(p.id()).orElseThrow().state());assertEquals("DELIVERED",r.only(p).state());
        }
    }
    @Test void brokenRoadDisruptionControlAndStockGatesKeepInputsAndUpkeepConserved()throws Exception {
        try(Rig r=rig()){
            Plan p=r.confirmed();r.stock=100;r.tick(0,0);assertEquals(1000,r.bread());r.stock=40;r.tick(1,1);assertEquals(990,r.bread());long upkeep=r.store.stock(r.source.cityId()).get(PLANKS);
            r.road=false;assertTrue(r.tick(2,2).isEmpty());r.road=true;r.disrupted=true;assertTrue(r.tick(3,3).isEmpty());r.disrupted=false;r.control=false;assertTrue(r.tick(4,4).isEmpty());r.control=true;r.alive=false;assertTrue(r.tick(5,5).isEmpty());
            assertEquals(0,r.only(p).progress());assertEquals(upkeep,r.store.stock(r.source.cityId()).get(PLANKS));assertEquals(990,r.bread());r.alive=true;assertEquals(1,r.tick(6,6).size());
        }
    }
    @Test void militaryAndTradeShareCapacityAndOnlyOneMaintenanceDebitPerPeriod()throws Exception {
        try(Rig r=rig()){
            Plan p=r.confirmed();r.tick(0,0);long upkeep=r.store.stock(r.source.cityId()).get(PLANKS);
            assertTrue(r.logistics.reserveMilitaryJourney(r.route,r.nation,250,r.auth(1)).isEmpty());
            assertTrue(r.tick(1,1).isEmpty());assertEquals(0,r.only(p).progress());assertEquals(upkeep-1,r.store.stock(r.source.cityId()).get(PLANKS));
            assertEquals(250,r.logistics.transportStatus(r.route,1).routeUsed());assertTrue(r.only(p).reason().contains("容量"));assertEquals(1,r.tick(2,2).size());
        }
    }
    @Test void mismatchedReceiptCannotReleaseEscrowOrScheduleAnotherBatch()throws Exception {
        try(Rig r=rig()){
            Plan p=r.confirmed();r.tick(0,0);Dispatch d=r.tick(1,1).getFirst();Request q=d.batch().request();Request wrong=new Request(q.transactionId(),q.actor(),q.nation(),q.sourceCity(),q.depotCity(),q.kind(),q.targetId(),q.targetCreatedAt(),q.destination(),11,q.description());
            r.service.finish(d,new Result(new Receipt(wrong,Outcome.DELIVERED,40,51,1000),""),2);r.tick(100,100000);assertEquals("REVIEW",r.only(p).state());assertEquals(990,r.bread());assertEquals(1,r.service.batches(p.id()).size());
        }
    }
    @Test void staleEvidenceChangedOwnershipAndNoncanonicalTermsAreRejected()throws Exception {
        try(Rig r=rig()){
            Plan p=r.confirmed();r.tick(10,1);assertThrows(SQLException.class,()->r.service.cancel(p.id(),r.actor,r.evidence(9)));r.owned=false;assertThrows(SQLException.class,()->r.service.draft(UUID.randomUUID(),r.terms,r.evidence(10)));
            String encoded=MilitaryCodec.encode(r.terms);assertEquals(r.terms,MilitaryCodec.decode(encoded));assertThrows(IllegalArgumentException.class,()->MilitaryCodec.decode(encoded+"AAAA"));assertThrows(UnsupportedOperationException.class,()->r.terms.costs().clear());
        }
    }
}
