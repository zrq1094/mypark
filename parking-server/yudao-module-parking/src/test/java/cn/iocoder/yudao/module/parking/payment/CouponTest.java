package cn.iocoder.yudao.module.parking.payment;

import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceContext;
import cn.iocoder.yudao.module.parkingdevice.dal.DeviceStore;
import cn.iocoder.yudao.module.parking.session.service.ParkingSessionService;
import cn.iocoder.yudao.module.parking.session.service.LaneGateRules;
import org.springframework.context.ApplicationEventPublisher;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CouponTest {
 @Test void lifecycle() throws Exception {
    var ds=new DriverManagerDataSource("jdbc:h2:mem:coupon;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
    var db=JdbcClient.create(ds);
    var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
    for(String sql:List.of(
      "CREATE TABLE park_project(id int,tenant_id int,capacity int,enabled int,deleted int)",
      "INSERT INTO park_project VALUES(2,1,10,1,0)",
      "CREATE TABLE park_coupon(id bigint auto_increment primary key,tenant_id bigint,project_id bigint,code varchar,name varchar,amount_cents bigint,status varchar,plate_no varchar,starts_at timestamp,ends_at timestamp,issued_by bigint,issued_at timestamp,request_id varchar)",
      "CREATE TABLE park_coupon_record(id bigint auto_increment primary key,tenant_id bigint,project_id bigint,coupon_id bigint,order_id bigint,discount_cents bigint,used_at timestamp,state varchar,operator_id bigint,finished_at timestamp,active_order bigint unique,active_coupon bigint unique,request_id varchar)",
      "CREATE TABLE park_wx_trade(tenant_id bigint,project_id bigint,order_id bigint,status varchar,expires_at timestamp,trade_no varchar)",
      "CREATE TABLE park_order(id bigint,tenant_id bigint,project_id bigint,session_id bigint,plate_no varchar,status varchar,original_cents bigint,discount_cents bigint,due_cents bigint,paid_cents bigint,paid_at timestamp)",
      "INSERT INTO park_order VALUES(3,1,2,4,'ABC','UNPAID',1000,0,1000,0,null)",
      "CREATE TABLE park_session(id bigint,tenant_id bigint,project_id bigint,status varchar,command_id varchar,plate_no varchar,vehicle_type varchar,last_event_id varchar,exit_lane_id bigint,exit_device_id bigint)",
      "INSERT INTO park_session VALUES(4,1,2,'PENDING_EXIT',null,'ABC','TEMPORARY','e',5,6)",
      "CREATE TABLE park_pass_record(id bigint,tenant_id bigint,project_id bigint,session_id bigint,plate_no varchar,event_id varchar,lane_id bigint,device_id bigint,historical int,decision varchar,direction varchar)",
      "INSERT INTO park_pass_record VALUES(7,1,2,4,'ABC','e',5,6,0,'PAYMENT_REQUIRED','EXIT')")) db.sql(sql).update();
    var scope=mock(ProjectAccess.class);
    when(scope.current()).thenReturn(new ProjectAccess.Scope(1,false,Set.of(2L)));
    var ledger=new ParkingLedger(db);
    var svc=new CouponService(scope,db,ledger);
    try(var auth=mockStatic(SecurityFrameworkUtils.class)){
      auth.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(9L);
      long now=System.currentTimeMillis();
      var issue=new CouponService.Issue(2,"test","ABC",250L,now-10000,now+60000,UUID.randomUUID().toString());
      db.sql("alter table park_coupon add merchant_id bigint").update();
      db.sql("""
          create table park_coupon_merchant(id bigint auto_increment primary key,tenant_id bigint,project_id bigint,
          user_id bigint,name varchar,contact_name varchar,phone varchar,address varchar,kind varchar,enabled int,
          max_cents bigint,allow_free int,issue_limit int,issued_count int default 0,remark varchar,updated_by bigint,
          updated_at timestamp,revision int default 1)
          """).update();
      db.sql("create table park_user_project(tenant_id bigint,project_id bigint,user_id bigint,deleted int)").update();
      db.sql("create table system_users(id bigint,tenant_id bigint,username varchar,nickname varchar,deleted int,status int)").update();
      db.sql("insert into park_user_project values(1,2,9,0)").update();
      db.sql("insert into system_users values(9,1,'shop','店员',0,0)").update();
      var perms=mock(cn.iocoder.yudao.module.system.api.permission.PermissionApi.class);
      when(perms.hasAnyPermissions(9L,"parking:merchant:issue")).thenReturn(true);
      when(perms.hasAnyPermissions(9L,"parking:coupon:query")).thenReturn(true);
      var merchants=new MerchantService(scope,ledger,db,perms);
      var shop=new MerchantService.Form(null,0,2,9,"商家","联系人","","","PARTNER",true,250,false,1,"");
      assertThrows(ServiceException.class,()->svc.issue(issue,false));
      assertTrue(merchants.save(shop));
      assertThrows(ServiceException.class,()->merchants.save(shop));
      assertThrows(ServiceException.class,()->merchants.list(3));
      assertThrows(ServiceException.class,()->svc.issue(new CouponService.Issue(2,"free",null,null,now-1000,now+60000,UUID.randomUUID().toString()),false));
      assertThrows(ServiceException.class,()->svc.issue(new CouponService.Issue(2,"large",null,251L,now-1000,now+60000,UUID.randomUUID().toString()),false));
      var code=svc.issue(issue,false);
      assertEquals(code,svc.issue(issue,false));
      assertEquals(1,merchants.mine(2).orElseThrow().issuedCount());
      assertThrows(ServiceException.class,()->svc.issue(new CouponService.Issue(2,"extra",null,1L,now-1000,now+60000,UUID.randomUUID().toString()),false));
      assertTrue(merchants.save(new MerchantService.Form(1L,1,2,9,"商家","联系人","","","PARTNER",false,250,true,0,"")));
      assertThrows(ServiceException.class,()->svc.issue(new CouponService.Issue(2,"off",null,1L,now-1000,now+60000,UUID.randomUUID().toString()),false));
      assertEquals(1,merchants.list(2).size());
      assertThrows(ServiceException.class,()->svc.list(9,false));
      db.sql("alter table park_coupon add changed_by bigint").update();
      db.sql("alter table park_coupon add changed_at timestamp").update();
      db.sql("create table park_coupon_audit(tenant_id bigint,project_id bigint,coupon_id bigint,operator_id bigint,action varchar,created_at timestamp)").update();
      assertEquals(1,svc.list(2,false).size());
      auth.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(10L);
      assertTrue(svc.list(2,false).isEmpty());
      var free=svc.issue(new CouponService.Issue(2,"free",null,null,now-1000,now+60000,UUID.randomUUID().toString()),true);
      auth.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(9L);
      var full=new CouponService.Use(2,3,7,"ABC",1000,free,UUID.randomUUID().toString());
      assertEquals(0,svc.preview(full).net());
      svc.change(new CouponService.Change(2,2,"DISABLED"));
      assertThrows(ServiceException.class,()->svc.apply(full));
      svc.change(new CouponService.Change(2,2,"ENABLED"));
      db.sql("update park_coupon set ends_at=timestamp '2020-01-01 00:00:00' where id=2").update();
      assertThrows(ServiceException.class,()->svc.apply(full));
      svc.change(new CouponService.Change(2,2,"REVOKED"));
      assertThrows(ServiceException.class,()->svc.change(new CouponService.Change(2,2,"ENABLED")));
      var use=new CouponService.Use(2,3,7,"ABC",1000,code,UUID.randomUUID().toString());
      assertEquals(750,svc.preview(use).net());
      db.sql("insert into park_wx_trade values(1,2,3,'REVIEW',null,'pay')").update();
      assertThrows(ServiceException.class,()->svc.apply(use));
      db.sql("delete from park_wx_trade").update();
      var pool=Executors.newFixedThreadPool(2);
      try {
        Callable<Boolean> attempt=()->{
          try(var user=mockStatic(SecurityFrameworkUtils.class)){
            user.when(SecurityFrameworkUtils::getLoginUserId).thenReturn(9L);
            tx.executeWithoutResult(t->svc.apply(new CouponService.Use(2,3,7,"ABC",1000,code,UUID.randomUUID().toString())));
            return true;
          } catch(ServiceException ex){return false;}
        };
        var results=pool.invokeAll(List.of(attempt,attempt));
        assertNotEquals(results.get(0).get(),results.get(1).get());
      } finally {pool.shutdownNow();}
      assertEquals(750,db.sql("select due_cents from park_order").query(Long.class).single());
      assertThrows(ServiceException.class,()->svc.apply(use));
      var race=Executors.newSingleThreadExecutor();
      var start=new CountDownLatch(1);
      var payment=race.submit(()->{
          start.await();
          return tx.execute(t->{
              ledger.lockProject(1,2);
              return db.sql("insert into park_wx_trade select 1,2,3,'CREATED',timestamp '2099-01-01 00:00:00','wx' from park_order where id=3 and status='UNPAID'").update();
          });
      });
      try {
          tx.executeWithoutResult(t->{
              ledger.lockProject(1,2);
              start.countDown();
              ledger.requireNoTrade(1,2,3);
              ledger.finishCoupon(1,2,3,false);
              db.sql("update park_order set status='CANCELLED' where id=3").update();
          });
          assertEquals(0,payment.get(5,TimeUnit.SECONDS));
      } finally {race.shutdownNow();}
      db.sql("update park_order set status='UNPAID'").update();
      db.sql("update park_order set due_cents=1000,discount_cents=0").update();
      svc.apply(use);
      svc.apply(use);
      db.sql("CREATE TABLE park_payment(tenant_id bigint,project_id bigint,order_id bigint,provider varchar,transaction_no varchar,amount_cents bigint,status varchar,simulated int,operator_id bigint,paid_at timestamp)").update();
      db.sql("CREATE TABLE park_desk_release(passage_id bigint,tenant_id bigint,project_id bigint,session_id bigint,order_id bigint,operator_id bigint,method varchar,amount_cents bigint,command_id varchar,released_at timestamp)").update();
      var devices=mock(DeviceStore.class);
      var sessions=mock(ParkingSessionService.class);
      var rules=mock(LaneGateRules.class);
      var camera=new DeviceContext(6,1,2,5,"TEST","HX","","1.21","","EXIT",true,true,false,"FK");
      when(devices.byId(6)).thenReturn(Optional.of(camera));
      var deskLedger=spy(ledger);
      var at=java.time.LocalDateTime.now();
      var visit=new ParkingLedger.Visit(4,1,2,"ABC","PENDING_EXIT","TEMPORARY",1L,8L,at.minusHours(1),5L,6L,null,"e",false);
      doReturn(Optional.of(visit)).when(deskLedger).visit(1,2,4);
      doReturn("TEMPORARY").when(deskLedger).vehicleType(eq(1L),eq(2L),eq("ABC"),any());
      db.sql("alter table park_order add rule_version_id bigint").update();
      db.sql("alter table park_order add calculated_at timestamp").update();
      when(sessions.releaseChargedVehicle(camera,visit,"TEMPORARY",9L,"CASH")).thenReturn("mock-command");
      var desk=new DeskChargeService(scope,deskLedger,devices,rules,sessions,null,db,mock(ApplicationEventPublisher.class));
      var cash=new DeskChargeService.Request(2,5,6,7,3,"ABC",750,DeskChargeService.Action.CASH);
      db.sql("insert into park_wx_trade values(1,2,3,'CREATED',timestamp '2099-01-01 00:00:00','wx')").update();
      assertThrows(ServiceException.class,()->desk.handle(new DeskChargeService.Request(2,5,6,7,3,"ABC",750,DeskChargeService.Action.CANCEL)));
      assertThrows(ServiceException.class,()->desk.handle(cash));
      assertTrue(ledger.reserved(1,2,3));
      db.sql("delete from park_wx_trade").update();
      tx.executeWithoutResult(t->desk.handle(cash));
      assertEquals(750,db.sql("select amount_cents from park_payment").query(Integer.class).single());
      assertThrows(ServiceException.class,()->desk.handle(cash));
      assertEquals("PENDING_EXIT",db.sql("select status from park_session").query(String.class).single());
      assertEquals(1,db.sql("select count(*) from park_coupon_record where state='USED'").query(Integer.class).single());
    }
 }
}
