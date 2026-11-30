package tech.kayys.andalus.model.catalog;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.*;
import java.time.Instant;
import java.util.*;

/** Durable JDBC ledger. Requires a transactional database with SELECT FOR UPDATE support. */
public final class JdbcUsageAccountingStore implements UsageAccountingStore {
 private final DataSource ds;
 public JdbcUsageAccountingStore(DataSource ds){this.ds=Objects.requireNonNull(ds);}
 public void initializeSchema(){
  String[] ddl={
   "CREATE TABLE IF NOT EXISTS andalus_model_budget(level_name VARCHAR(32) NOT NULL,scope_id VARCHAR(255) NOT NULL,currency CHAR(3) NOT NULL,budget_limit DECIMAL(38,12) NOT NULL,spent DECIMAL(38,12) NOT NULL,reserved DECIMAL(38,12) NOT NULL,PRIMARY KEY(level_name,scope_id),CHECK(budget_limit>=0),CHECK(spent>=0),CHECK(reserved>=0))",
   "CREATE TABLE IF NOT EXISTS andalus_model_reservation(reservation_id VARCHAR(255) PRIMARY KEY,invocation_id VARCHAR(255) NOT NULL,currency CHAR(3) NOT NULL,original_amount DECIMAL(38,12) NOT NULL,remaining_amount DECIMAL(38,12) NOT NULL,state VARCHAR(32) NOT NULL,created_at TIMESTAMP WITH TIME ZONE NOT NULL)",
   "CREATE TABLE IF NOT EXISTS andalus_model_reservation_scope(reservation_id VARCHAR(255) NOT NULL,level_name VARCHAR(32) NOT NULL,scope_id VARCHAR(255) NOT NULL,PRIMARY KEY(reservation_id,level_name),FOREIGN KEY(reservation_id) REFERENCES andalus_model_reservation(reservation_id))",
   "CREATE TABLE IF NOT EXISTS andalus_model_usage_event(event_id VARCHAR(255) PRIMARY KEY,reservation_id VARCHAR(255) NOT NULL,invocation_id VARCHAR(255) NOT NULL,provider_id VARCHAR(255) NOT NULL,model_id VARCHAR(512) NOT NULL,model_revision VARCHAR(255),input_tokens BIGINT NOT NULL,output_tokens BIGINT NOT NULL,cached_input_tokens BIGINT NOT NULL,reasoning_output_tokens BIGINT NOT NULL,usage_source VARCHAR(32) NOT NULL,pricing_status VARCHAR(32) NOT NULL,currency CHAR(3),actual_cost DECIMAL(38,12),observed_at TIMESTAMP WITH TIME ZONE NOT NULL,FOREIGN KEY(reservation_id) REFERENCES andalus_model_reservation(reservation_id))"
  };
  tx(c->{try(Statement s=c.createStatement()){for(String q:ddl)s.execute(q);}return null;});
 }
 /** Administrative-only API; authorize scope changes before calling. */
 public void configureBudget(BudgetScope scope,String currency,BigDecimal limit){
  Objects.requireNonNull(scope,"scope");
  String cur=currency(currency);nonNegative(limit);
  tx(c->{
   // Serialize administrative changes with reservations/reconciliation for this scope.
   try(PreparedStatement q=c.prepareStatement("SELECT currency,spent,reserved FROM andalus_model_budget WHERE level_name=? AND scope_id=? FOR UPDATE")){
    q.setString(1,scope.level().name());q.setString(2,scope.scopeId());
    try(ResultSet x=q.executeQuery()){
     if(x.next()){
      String existingCurrency=x.getString(1).trim();
      BigDecimal spent=x.getBigDecimal(2), reserved=x.getBigDecimal(3);
      if(!existingCurrency.equals(cur)&&(spent.signum()!=0||reserved.signum()!=0))
       throw new IllegalStateException("budget currency cannot change while spent or reserved balances exist");
      try(PreparedStatement u=c.prepareStatement("UPDATE andalus_model_budget SET currency=?,budget_limit=? WHERE level_name=? AND scope_id=?")){
       u.setString(1,cur);u.setBigDecimal(2,limit);u.setString(3,scope.level().name());u.setString(4,scope.scopeId());u.executeUpdate();
      }
      return null;
     }
    }
   }
   try(PreparedStatement i=c.prepareStatement("INSERT INTO andalus_model_budget VALUES(?,?,?, ?,0,0)")){
    i.setString(1,scope.level().name());i.setString(2,scope.scopeId());i.setString(3,cur);i.setBigDecimal(4,limit);i.executeUpdate();
   }
   return null;
  });
 }
 @Override public ReservationResult reserve(ReservationRequest r){return tx(c->{
  ReservationSnapshot old=reservation(c,r.reservationId(),true);if(old!=null)return replay(old,r);
  List<Row> rows=lockScopes(c,r.scopes());
  for(Row b:rows)if(!b.currency.equals(r.currency())||b.spent.add(b.reserved).add(r.amount()).compareTo(b.limit)>0)
   return new ReservationResult(ReservationStatus.REJECTED_BUDGET,r.reservationId(),r.currency(),BigDecimal.ZERO,Optional.of(b.scope.level()+":"+b.scope.scopeId()));
  old=reservation(c,r.reservationId(),true);if(old!=null)return replay(old,r);
  try(PreparedStatement i=c.prepareStatement("INSERT INTO andalus_model_reservation VALUES(?,?,?,?,?,'HELD',?)")){
   i.setString(1,r.reservationId());i.setString(2,r.invocationId());i.setString(3,r.currency());i.setBigDecimal(4,r.amount());i.setBigDecimal(5,r.amount());i.setTimestamp(6,Timestamp.from(r.createdAt()));i.executeUpdate();}
  for(Row b:rows){try(PreparedStatement u=c.prepareStatement("UPDATE andalus_model_budget SET reserved=reserved+? WHERE level_name=? AND scope_id=?")){
   u.setBigDecimal(1,r.amount());u.setString(2,b.scope.level().name());u.setString(3,b.scope.scopeId());u.executeUpdate();}
   try(PreparedStatement i=c.prepareStatement("INSERT INTO andalus_model_reservation_scope VALUES(?,?,?)")){i.setString(1,r.reservationId());i.setString(2,b.scope.level().name());i.setString(3,b.scope.scopeId());i.executeUpdate();}}
  return new ReservationResult(ReservationStatus.RESERVED,r.reservationId(),r.currency(),r.amount(),Optional.empty());
 });}
 @Override public ReconciliationResult reconcile(ReconciliationRequest r){return tx(c->{
  Event e=event(c,r.eventId());
  boolean resolvingUnpriced=e!=null&&e.reservation.equals(r.reservationId())&&e.invocation.equals(r.invocationId())&&e.cost==null;
  if(e!=null&&!resolvingUnpriced){boolean same=e.reservation.equals(r.reservationId())&&e.invocation.equals(r.invocationId())&&e.cost!=null&&e.cost.compareTo(r.actualCost())==0&&Objects.equals(e.currency,r.currency())&&sameUsage(e,r.usage());
   return new ReconciliationResult(same?ReconciliationStatus.REPLAYED:ReconciliationStatus.IDEMPOTENCY_CONFLICT,r.reservationId(),r.eventId(),same?e.cost:BigDecimal.ZERO,BigDecimal.ZERO);}
  ReservationSnapshot rs=reservation(c,r.reservationId(),true);if(rs==null)return new ReconciliationResult(ReconciliationStatus.RESERVATION_NOT_FOUND,r.reservationId(),r.eventId(),BigDecimal.ZERO,BigDecimal.ZERO);
  if(!rs.invocationId().equals(r.invocationId())||!rs.currency().equals(r.currency())||rs.state()!=ReservationState.HELD)return new ReconciliationResult(ReconciliationStatus.IDEMPOTENCY_CONFLICT,r.reservationId(),r.eventId(),BigDecimal.ZERO,BigDecimal.ZERO);
  List<Row> rows=lockScopes(c,rs.scopes());
  if(resolvingUnpriced)updateUnpricedEvent(c,r);else insertEvent(c,r,UsageCostEstimate.Status.KNOWN,r.currency(),r.actualCost());
  for(Row b:rows)try(PreparedStatement u=c.prepareStatement("UPDATE andalus_model_budget SET reserved=reserved-?,spent=spent+? WHERE level_name=? AND scope_id=?")){
   u.setBigDecimal(1,rs.remainingReserved());u.setBigDecimal(2,r.actualCost());u.setString(3,b.scope.level().name());u.setString(4,b.scope.scopeId());u.executeUpdate();}
  try(PreparedStatement u=c.prepareStatement("UPDATE andalus_model_reservation SET remaining_amount=0,state='RECONCILED' WHERE reservation_id=?")){u.setString(1,r.reservationId());u.executeUpdate();}
  return new ReconciliationResult(ReconciliationStatus.RECONCILED,r.reservationId(),r.eventId(),r.actualCost(),r.actualCost().subtract(rs.remainingReserved()).max(BigDecimal.ZERO));
 });}
 @Override public UnpricedUsageResult recordUnpricedUsage(UnpricedUsageRequest r){return tx(c->{
  Event e=event(c,r.eventId());if(e!=null){boolean same=e.reservation.equals(r.reservationId())&&e.invocation.equals(r.invocationId())&&e.cost==null&&sameUsage(e,r.usage());return new UnpricedUsageResult(same,same,r.eventId());}
  ReservationSnapshot rs=reservation(c,r.reservationId(),true);if(rs==null||!rs.invocationId().equals(r.invocationId())||rs.state()!=ReservationState.HELD)throw new IllegalStateException("unpriced usage requires a matching held reservation");
  ModelUsage u=r.usage();try(PreparedStatement s=c.prepareStatement("INSERT INTO andalus_model_usage_event VALUES(?,?,?,?,?,?,?,?,?,?,?,?,NULL,NULL,?)")){
   s.setString(1,r.eventId());s.setString(2,r.reservationId());s.setString(3,r.invocationId());s.setString(4,u.providerId());s.setString(5,u.modelId());s.setString(6,u.modelRevision().orElse(null));s.setLong(7,u.inputTokens());s.setLong(8,u.outputTokens());s.setLong(9,u.cachedInputTokens());s.setLong(10,u.reasoningOutputTokens());s.setString(11,u.source().name());s.setString(12,r.estimate().status().name());s.setTimestamp(13,Timestamp.from(r.observedAt()));s.executeUpdate();}
  return new UnpricedUsageResult(true,true,r.eventId());
 });}
 @Override public ReleaseResult release(ReleaseRequest r){return tx(c->{
  ReservationSnapshot rs=reservation(c,r.reservationId(),true);if(rs==null)return new ReleaseResult(false,false,r.reservationId());if(rs.state()==ReservationState.RELEASED)return new ReleaseResult(false,true,r.reservationId());
  if(rs.state()!=ReservationState.HELD)throw new IllegalStateException("only held reservations can be released");
  try(PreparedStatement q=c.prepareStatement("SELECT COUNT(*) FROM andalus_model_usage_event WHERE reservation_id=? AND actual_cost IS NULL")){q.setString(1,r.reservationId());try(ResultSet x=q.executeQuery()){x.next();if(x.getLong(1)>0)throw new IllegalStateException("unpriced usage must be resolved before release");}}
  List<Row> rows=lockScopes(c,rs.scopes());for(Row b:rows)try(PreparedStatement u=c.prepareStatement("UPDATE andalus_model_budget SET reserved=reserved-? WHERE level_name=? AND scope_id=?")){
   u.setBigDecimal(1,rs.remainingReserved());u.setString(2,b.scope.level().name());u.setString(3,b.scope.scopeId());u.executeUpdate();}
  try(PreparedStatement u=c.prepareStatement("UPDATE andalus_model_reservation SET remaining_amount=0,state='RELEASED' WHERE reservation_id=?")){u.setString(1,r.reservationId());u.executeUpdate();}
  return new ReleaseResult(true,false,r.reservationId());
 });}
 @Override public Optional<ReservationSnapshot> findReservation(String id){return tx(c->Optional.ofNullable(reservation(c,id,false)));}
 private static ReservationResult replay(ReservationSnapshot o,ReservationRequest r){boolean same=o.invocationId().equals(r.invocationId())&&o.currency().equals(r.currency())&&o.originalAmount().compareTo(r.amount())==0&&o.scopes().equals(r.scopes());return new ReservationResult(same?ReservationStatus.REPLAYED:ReservationStatus.IDEMPOTENCY_CONFLICT,r.reservationId(),r.currency(),same?o.originalAmount():BigDecimal.ZERO,Optional.empty());}
 private static List<Row> lockScopes(Connection c,List<BudgetScope> scopes)throws SQLException{List<Row> out=new ArrayList<>();for(BudgetScope s:scopes.stream().sorted(Comparator.comparing(BudgetScope::level)).toList())try(PreparedStatement q=c.prepareStatement("SELECT currency,budget_limit,spent,reserved FROM andalus_model_budget WHERE level_name=? AND scope_id=? FOR UPDATE")){q.setString(1,s.level().name());q.setString(2,s.scopeId());try(ResultSet x=q.executeQuery()){if(!x.next())throw new IllegalStateException("budget is not configured for "+s.level()+":"+s.scopeId());out.add(new Row(s,x.getString(1).trim(),x.getBigDecimal(2),x.getBigDecimal(3),x.getBigDecimal(4)));}}return out;}
 private static ReservationSnapshot reservation(Connection c,String id,boolean lock)throws SQLException{try(PreparedStatement q=c.prepareStatement("SELECT invocation_id,currency,original_amount,remaining_amount,state FROM andalus_model_reservation WHERE reservation_id=?"+(lock?" FOR UPDATE":""))){q.setString(1,id);try(ResultSet x=q.executeQuery()){if(!x.next())return null;List<BudgetScope> scopes=new ArrayList<>();try(PreparedStatement s=c.prepareStatement("SELECT level_name,scope_id FROM andalus_model_reservation_scope WHERE reservation_id=? ORDER BY level_name")){s.setString(1,id);try(ResultSet z=s.executeQuery()){while(z.next())scopes.add(new BudgetScope(BudgetScope.Level.valueOf(z.getString(1)),z.getString(2)));}}return new ReservationSnapshot(id,x.getString(1),x.getString(2).trim(),x.getBigDecimal(3),x.getBigDecimal(4),ReservationState.valueOf(x.getString(5)),scopes);}}}
 private static Event event(Connection c,String id)throws SQLException{try(PreparedStatement q=c.prepareStatement("SELECT reservation_id,invocation_id,currency,actual_cost,provider_id,model_id,model_revision,input_tokens,output_tokens,cached_input_tokens,reasoning_output_tokens,usage_source FROM andalus_model_usage_event WHERE event_id=?")){q.setString(1,id);try(ResultSet x=q.executeQuery()){return x.next()?new Event(x.getString(1),x.getString(2),x.getString(3)==null?null:x.getString(3).trim(),x.getBigDecimal(4),x.getString(5),x.getString(6),x.getString(7),x.getLong(8),x.getLong(9),x.getLong(10),x.getLong(11),x.getString(12)):null;}}}
 private static boolean sameUsage(Event e,ModelUsage u){return e.provider.equals(u.providerId())&&e.model.equals(u.modelId())&&Objects.equals(e.revision,u.modelRevision().orElse(null))&&e.input==u.inputTokens()&&e.output==u.outputTokens()&&e.cached==u.cachedInputTokens()&&e.reasoning==u.reasoningOutputTokens()&&e.source.equals(u.source().name());}
 private static void insertEvent(Connection c,ReconciliationRequest r,UsageCostEstimate.Status status,String currency,BigDecimal cost)throws SQLException{ModelUsage u=r.usage();try(PreparedStatement s=c.prepareStatement("INSERT INTO andalus_model_usage_event VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")){s.setString(1,r.eventId());s.setString(2,r.reservationId());s.setString(3,r.invocationId());s.setString(4,u.providerId());s.setString(5,u.modelId());s.setString(6,u.modelRevision().orElse(null));s.setLong(7,u.inputTokens());s.setLong(8,u.outputTokens());s.setLong(9,u.cachedInputTokens());s.setLong(10,u.reasoningOutputTokens());s.setString(11,u.source().name());s.setString(12,status.name());s.setString(13,currency);s.setBigDecimal(14,cost);s.setTimestamp(15,Timestamp.from(r.reconciledAt()));s.executeUpdate();}}
 private static void updateUnpricedEvent(Connection c,ReconciliationRequest r)throws SQLException{
  ModelUsage u=r.usage();
  try(PreparedStatement s=c.prepareStatement("UPDATE andalus_model_usage_event SET pricing_status='KNOWN',currency=?,actual_cost=?,observed_at=? WHERE event_id=? AND reservation_id=? AND invocation_id=? AND provider_id=? AND model_id=? AND ((model_revision IS NULL AND ? IS NULL) OR model_revision=?) AND input_tokens=? AND output_tokens=? AND cached_input_tokens=? AND reasoning_output_tokens=? AND usage_source=? AND actual_cost IS NULL")){
   s.setString(1,r.currency());s.setBigDecimal(2,r.actualCost());s.setTimestamp(3,Timestamp.from(r.reconciledAt()));s.setString(4,r.eventId());s.setString(5,r.reservationId());s.setString(6,r.invocationId());s.setString(7,u.providerId());s.setString(8,u.modelId());s.setString(9,u.modelRevision().orElse(null));s.setString(10,u.modelRevision().orElse(null));s.setLong(11,u.inputTokens());s.setLong(12,u.outputTokens());s.setLong(13,u.cachedInputTokens());s.setLong(14,u.reasoningOutputTokens());s.setString(15,u.source().name());
   if(s.executeUpdate()!=1)throw new IllegalStateException("unpriced usage event identity does not match reconciliation payload");
  }
 }
 private <T>T tx(SqlWork<T>w){try(Connection c=ds.getConnection()){c.setAutoCommit(false);try{T v=w.run(c);c.commit();return v;}catch(Exception e){try{c.rollback();}catch(SQLException x){e.addSuppressed(x);}if(e instanceof RuntimeException re)throw re;throw new IllegalStateException(e);}}catch(SQLException e){throw new IllegalStateException("usage ledger database failure",e);}}
 private static String currency(String s){if(s==null||!s.trim().toUpperCase(Locale.ROOT).matches("[A-Z]{3}"))throw new IllegalArgumentException("invalid ISO currency");return s.trim().toUpperCase(Locale.ROOT);}
 private static void nonNegative(BigDecimal n){Objects.requireNonNull(n);if(n.signum()<0)throw new IllegalArgumentException("limit must not be negative");}
 @FunctionalInterface private interface SqlWork<T>{T run(Connection c)throws Exception;}
 private record Row(BudgetScope scope,String currency,BigDecimal limit,BigDecimal spent,BigDecimal reserved){}
 private record Event(String reservation,String invocation,String currency,BigDecimal cost,String provider,String model,String revision,long input,long output,long cached,long reasoning,String source){}
}