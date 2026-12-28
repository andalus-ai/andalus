package tech.kayys.andalus.model.catalog;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class JdbcUsageAccountingStoreTest {
 private JdbcUsageAccountingStore store; private UsageAccountingStore.BudgetScope org,tenant;
 @BeforeEach void setup(){JdbcDataSource ds=new JdbcDataSource();ds.setURL("jdbc:h2:mem:ledger"+System.nanoTime()+";DB_CLOSE_DELAY=-1");store=new JdbcUsageAccountingStore(ds);store.initializeSchema();org=new UsageAccountingStore.BudgetScope(UsageAccountingStore.BudgetScope.Level.ORGANIZATION,"org");tenant=new UsageAccountingStore.BudgetScope(UsageAccountingStore.BudgetScope.Level.TENANT,"tenant");store.configureBudget(org,"USD",new BigDecimal("10"));store.configureBudget(tenant,"USD",new BigDecimal("5"));}
 @Test void reservesAtomicallyAndReplays(){var r=req("r1",new BigDecimal("2"));assertEquals(UsageAccountingStore.ReservationStatus.RESERVED,store.reserve(r).status());assertEquals(UsageAccountingStore.ReservationStatus.REPLAYED,store.reserve(r).status());}
 @Test void rejectsIfAnyScopeWouldExceedBudget(){assertEquals(UsageAccountingStore.ReservationStatus.REJECTED_BUDGET,store.reserve(req("r2",new BigDecimal("6"))).status());assertTrue(store.findReservation("r2").isEmpty());}
 @Test void currencyCannotChangeWhileBudgetHasOutstandingReservation(){
  assertEquals(UsageAccountingStore.ReservationStatus.RESERVED,store.reserve(req("currency-lock",BigDecimal.ONE)).status());
  assertThrows(IllegalStateException.class,()->store.configureBudget(org,"EUR",new BigDecimal("20")));
  assertEquals(UsageAccountingStore.ReservationStatus.REJECTED_BUDGET,store.reserve(new UsageAccountingStore.ReservationRequest("currency-check","i-currency-check","EUR",BigDecimal.ONE,List.of(org),Instant.now())).status());
 }
 @Test void currencyCanChangeWhenBudgetHasNoHistoricalBalances(){
  store.configureBudget(org,"EUR",new BigDecimal("20"));
  var request=new UsageAccountingStore.ReservationRequest("currency-change","i-currency-change","EUR",BigDecimal.ONE,List.of(org),Instant.now());
  assertEquals(UsageAccountingStore.ReservationStatus.RESERVED,store.reserve(request).status());
 }
 @Test void unknownUsageRemainsHeldAndCannotBeReleased(){store.reserve(req("r3",BigDecimal.ONE));var estimate=UsageCostEstimate.unknown(UsageCostEstimate.Status.UNKNOWN_RATE,"missing");store.recordUnpricedUsage(new UsageAccountingStore.UnpricedUsageRequest("r3","e3","i-r3",usage(),estimate,Instant.now()));assertEquals(UsageAccountingStore.ReservationState.HELD,store.findReservation("r3").orElseThrow().state());assertThrows(IllegalStateException.class,()->store.release(new UsageAccountingStore.ReleaseRequest("r3","cancel",Instant.now())));}
 @Test void reconciliationRecordsActualCostAndOverrun(){store.reserve(req("r4",BigDecimal.ONE));var r=new UsageAccountingStore.ReconciliationRequest("r4","e4","i-r4",usage(),"USD",new BigDecimal("1.50"),Instant.now());assertEquals(0,new BigDecimal("0.50").compareTo(store.reconcile(r).reservationOverrun()));assertEquals(UsageAccountingStore.ReconciliationStatus.REPLAYED,store.reconcile(r).status());}
 @Test void resolvesPreviouslyUnpricedEventWithoutLosingItsIdentity(){
  store.reserve(req("r5",BigDecimal.ONE));var u=usage();var estimate=UsageCostEstimate.unknown(UsageCostEstimate.Status.UNKNOWN_RATE,"rate pending");
  store.recordUnpricedUsage(new UsageAccountingStore.UnpricedUsageRequest("r5","e5","i-r5",u,estimate,Instant.now()));
  var priced=new UsageAccountingStore.ReconciliationRequest("r5","e5","i-r5",u,"USD",new BigDecimal("0.25"),Instant.now());
  assertEquals(UsageAccountingStore.ReconciliationStatus.RECONCILED,store.reconcile(priced).status());
  assertEquals(UsageAccountingStore.ReservationState.RECONCILED,store.findReservation("r5").orElseThrow().state());
 }
 private UsageAccountingStore.ReservationRequest req(String id,BigDecimal amount){return new UsageAccountingStore.ReservationRequest(id,"i-"+id,"USD",amount,List.of(org,tenant),Instant.now());}
 private ModelUsage usage(){return new ModelUsage("provider","model",Optional.empty(),10,5,0,0,ModelUsage.Source.PROVIDER_REPORTED,Instant.now());}
}