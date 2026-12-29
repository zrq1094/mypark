package cn.iocoder.yudao.module.parking.vehicle;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.monitor.ParkingReadService;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.module.parking.vehicle.ParkingConfigurationService.MonthlyForm;
import org.junit.jupiter.api.Test;
import jakarta.validation.Validation;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MonthlyVehicleTest {
    private final Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
    @Test void ownerAndAreaScope() {
        db.sql("CREATE TABLE park_area(id bigint,tenant_id bigint,project_id bigint,enabled int,deleted int,name varchar)").update();
        db.sql("INSERT INTO park_area VALUES(7,1,2,1,0,'A'),(8,1,3,1,0,'B')").update();
        db.sql("CREATE TABLE park_lane(id bigint,tenant_id bigint,project_id bigint,area_id bigint,deleted int)").update();
        db.sql("INSERT INTO park_lane VALUES(11,1,2,7,0),(12,1,2,17,0)").update();
        assertEquals(1,service.monthlyAreas(2).size());
        var f=form(null,"AA","BB");
        java.util.function.Function<Long,MonthlyForm> scoped=area -> new MonthlyForm(null,2,f.plates(),f.startsAt(),f.endsAt(),5L,
                "","",2,"","","",19998L,0,"",1,0,List.of(area),List.of("first","second"));
        assertThrows(ServiceException.class,()->service.saveMonthly(scoped.apply(8L),false));
        long id=service.saveMonthly(scoped.apply(7L),false);
        String no=db.sql("SELECT owner_no FROM park_month_card").query(String.class).single();
        assertTrue(no.matches("[0-9]{8}"));
        assertFalse(ledger.restrictedArea(1,2,"AA",now,null,11L));
        assertTrue(ledger.restrictedArea(1,2,"BB",now,null,12L));
        assertTrue(ledger.restrictedArea(1,2,"BB",now,17L,null));
        service.saveMonthly(form(id,"AA","CC"),true);
        assertEquals(no,db.sql("SELECT owner_no FROM park_month_card").query(String.class).single());
        assertTrue(ledger.restrictedArea(1,2,"CC",now,17L,null));
    }

    private MonthlyForm form(Long id, String... plates) {
        return new MonthlyForm(id,2,List.of(plates),now.minusSeconds(20),now.minusSeconds(20).atZone(java.time.ZoneId.of("Asia/Shanghai")).plusMonths(1).toInstant(),5L,
                "A1","东区",2,"测试","13800000000","一栋",19998L,12001,"备注",1,0,null,null);
    }

    private final DriverManagerDataSource source = new DriverManagerDataSource(
            "jdbc:h2:mem:"+java.util.UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1");
    private final JdbcClient db = JdbcClient.create(source);
    private final ProjectAccess access = mock(ProjectAccess.class);
    private final ParkingLedger ledger = new ParkingLedger(db);
    private final VehicleTypeService types = new VehicleTypeService(access,db);
    private final MonthlyRateService rates = new MonthlyRateService(access,db,ledger,types);
    private final ParkingConfigurationService service = new ParkingConfigurationService(access,ledger,null,db,types,rates);

    @org.junit.jupiter.api.BeforeEach void setup() {
        db.sql("CREATE TABLE park_project(id BIGINT, tenant_id BIGINT,capacity INT,enabled INT,deleted INT,timezone VARCHAR)").update();
        db.sql("INSERT INTO park_project VALUES(2,1,10,1,0,'Asia/Shanghai'),(3,1,10,1,0,'Asia/Shanghai')").update();
        db.sql("CREATE TABLE park_month_rate(tenant_id BIGINT,project_id BIGINT,vehicle_type_id BIGINT,month_cents BIGINT,quarter_cents BIGINT,half_year_cents BIGINT,year_cents BIGINT)").update();
        db.sql("CREATE TABLE park_vehicle_type(id BIGINT,tenant_id BIGINT,name VARCHAR,category VARCHAR,deleted INT)").update();
        db.sql("INSERT INTO park_vehicle_type VALUES(5,1,'固定月租','MONTHLY',0)").update();
        db.sql("""
                CREATE TABLE park_month_card(owner_no varchar,area_ids varchar,plate_notes varchar,id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,project_id BIGINT,
                  plate_no VARCHAR,starts_at TIMESTAMP,ends_at TIMESTAMP,vehicle_type_id BIGINT,space_no VARCHAR,
                  space_name VARCHAR,space_count INT,owner_name VARCHAR,mobile VARCHAR,address VARCHAR,due_cents BIGINT,
                  paid_cents BIGINT,remark VARCHAR,package_months INT,revision INT DEFAULT 0,renewal_start TIMESTAMP,deleted INT DEFAULT 0,enabled INT DEFAULT 1)
                """).update();
        db.sql("""
                CREATE TABLE park_month_renewal(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,project_id BIGINT,card_id BIGINT,card_revision INT,
                  plate_no VARCHAR,vehicle_type_id BIGINT,space_count INT,previous_start TIMESTAMP,previous_end TIMESTAMP,
                  previous_months INT,previous_due BIGINT,previous_paid BIGINT,starts_at TIMESTAMP,ends_at TIMESTAMP,
                  package_months INT,unit_cents BIGINT,due_cents BIGINT,paid_cents BIGINT,payment_method VARCHAR,operator_id BIGINT,created_at TIMESTAMP,
                  UNIQUE(tenant_id,project_id,card_id,card_revision))
                """).update();
        db.sql("CREATE TABLE park_month_plate(tenant_id BIGINT,project_id BIGINT,card_id BIGINT,plate_no VARCHAR)").update();
        db.sql("""
                CREATE VIEW park_month_access AS SELECT c.id,c.tenant_id,c.project_id,p.plate_no,c.starts_at,c.ends_at,
                  c.enabled,c.vehicle_type_id FROM park_month_card c JOIN park_month_plate p ON p.card_id=c.id
                  AND p.tenant_id=c.tenant_id AND p.project_id=c.project_id WHERE c.deleted=0
                """).update();
        for (String table : List.of("park_vehicle","park_blacklist","park_vehicle_auth")) {
            db.sql("CREATE TABLE "+table+"(tenant_id BIGINT,project_id BIGINT,plate_no VARCHAR,vehicle_type VARCHAR,"
                    +"enabled INT,authorization_type VARCHAR,starts_at TIMESTAMP,ends_at TIMESTAMP)").update();
        }
        when(access.current()).thenReturn(new ProjectAccess.Scope(1,false,Set.of(2L,3L)));
        rates.save(new MonthlyRateService.Prices(2,5,9999L,null,null,null));
    }

    @Test void paymentPageCombinesOnlyCollectedRenewalsInScope() {
        db.sql("""
            CREATE TABLE park_payment(id BIGINT,tenant_id BIGINT,project_id BIGINT,order_id BIGINT,
              transaction_no VARCHAR,provider VARCHAR,amount_cents BIGINT,simulated INT,status VARCHAR,paid_at TIMESTAMP)
            """).update();
        db.sql("CREATE TABLE park_order(id BIGINT,tenant_id BIGINT,project_id BIGINT,plate_no VARCHAR)").update();
        db.sql("INSERT INTO park_order VALUES(8,1,2,'湘A12345'),(8,1,3,'OTHER'),(8,2,2,'OTHER')").update();
        db.sql("INSERT INTO park_payment VALUES(1,1,2,8,'TX','CASH',100,0,'SUCCESS','2026-01-01'),(2,2,2,9,'X','CASH',100,0,'SUCCESS','2026-01-01')").update();
        db.sql("""
            INSERT INTO park_month_renewal(id,tenant_id,project_id,paid_cents,payment_method,created_at)
            VALUES(1,1,2,235,'RCB','2026-01-02'),(2,1,2,0,NULL,'2026-01-03'),(3,1,3,500,NULL,'2026-01-04')
            """).update();
        var reads = new ParkingReadService(db,access);
        var page = new PageParam();
        page.setPageSize(1);
        db.sql("UPDATE park_month_renewal SET plate_no='湘B12345,湘C98765',created_at='2026-01-02 00:00:00.999' WHERE id=1").update();
        var all = reads.payments(2,page,null,null,null,null,null);
        assertEquals(2L,all.getTotal());
        var row = all.getList().get(0);
        assertEquals("MONTHLY_RENEWAL",row.get("chargeType"));
        assertEquals("RCB",row.get("paymentMethod"));
        assertEquals(235L,row.get("amountCents"));
        assertEquals(1L,reads.payments(2,page,"CASH","TEMPORARY",null,null,null).getTotal());
        assertEquals(0L,reads.payments(2,page,"CASH","MONTHLY_RENEWAL",null,null,null).getTotal());
        assertThrows(ServiceException.class,()->reads.payments(4,page,null,null,null,null,null));
        long start = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli();
        long end = start + 86400000L;
        assertEquals("湘A12345",reads.payments(2,page,"CASH","TEMPORARY"," a123 ",start,end-1000)
                .getList().get(0).get("plateNo"));
        assertEquals(2L,reads.payments(2,page,null,null,"12345",start,end).getTotal());
        assertEquals(1L,reads.payments(2,page,null,null,null,start+1000,end).getTotal());
        assertEquals(0L,reads.payments(2,page,null,null,"C987",null,end-1000).getTotal());
        assertEquals("湘B12345,湘C98765",reads.payments(2,page,"RCB","MONTHLY_RENEWAL","C987",end,end)
                .getList().get(0).get("plateNo"));
        assertThrows(ServiceException.class,()->reads.payments(2,page,null,null,null,end,start));
    }

    @Test void lifecycle() {
        var reads = new ParkingReadService(db,access);
        assertThrows(ServiceException.class,()->service.saveMonthly(form(null,"Ab","AB"),false));
        long id = service.saveMonthly(form(null,"湘a11111","湘B22222"),false);
        assertEquals("MONTHLY",ledger.vehicleType(1,2,"湘B22222",now));
        assertEquals("TEMPORARY",ledger.vehicleType(1,3,"湘B22222",now));
        var page = reads.page("vehicle/monthly",2,new PageParam(),"22222");
        assertEquals(1L,page.getTotal());
        var row = page.getList().get(0);
        assertEquals("湘A11111,湘B22222",row.get("plateNo"));
        assertEquals("固定月租",row.get("typeName"));
        assertEquals(12001L,row.get("paidCents"));
        assertEquals(2,row.get("spaceCount"));
        assertThrows(ServiceException.class,()->service.saveMonthly(form(null,"湘B22222"),false));
        assertThrows(ServiceException.class,()->service.deleteMonthly(3,id));
        assertThrows(ServiceException.class,()->service.deleteMonthly(4,id));
        service.saveMonthly(form(id,"湘C33333","湘D44444"),true);
        assertEquals("TEMPORARY",ledger.vehicleType(1,2,"湘B22222",now));
        assertEquals("MONTHLY",ledger.vehicleType(1,2,"湘D44444",now));
        service.deleteMonthly(2,id);
        assertEquals("TEMPORARY",ledger.vehicleType(1,2,"湘D44444",now));
        assertEquals(0L,reads.page("vehicle/monthly",2,new PageParam(),null).getTotal());
        assertThrows(ServiceException.class,()->service.saveMonthly(form(id,"湘A11111"),true));
    }

    private MockMultipartFile file(byte[] template, String... numbers) throws IOException {
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(template)); var out = new ByteArrayOutputStream()) {
            var sheet = book.getSheetAt(0);
            assertEquals(2,sheet.getDataValidations().size());
            assertEquals("固定月租",book.getSheetAt(1).getRow(1).getCell(1).getStringCellValue());
            int index = 1;
            for (var plate : numbers) {
                var row = sheet.createRow(index++);
                row.createCell(0).setCellValue(plate);
                row.createCell(1).setCellValue("固定月租");
                row.createCell(2).setCellValue(1);
                row.createCell(3).setCellValue("2027-01-01 00:00:00");
                var end = row.createCell(4);
                end.setCellValue(java.time.LocalDate.of(2027,2,1));
                var dateStyle = book.createCellStyle();
                dateStyle.setDataFormat(book.createDataFormat().getFormat("yyyy-mm-dd"));
                end.setCellStyle(dateStyle);
                row.createCell(8).setCellValue(13800000000L);
                row.createCell(10).setCellValue(99.99);
                row.createCell(11).setCellValue("88.08");
                if (!plate.equals("MISSING")) row.createCell(13).setCellValue("月套餐");
                if (plate.equals("PACKAGE")) {
                    row.createCell(13).setCellValue("季套餐");
                    row.getCell(2).setCellValue(2);
                    row.getCell(4).setBlank();
                    row.getCell(10).setBlank();
                }
                if (plate.startsWith("CUSTOM")) {
                    row.getCell(13).setCellValue("自定义");
                    row.getCell(2).setCellValue(3);
                    row.getCell(4).setCellValue("2027-02-13 12:30:00");
                    if (plate.equals("CUSTOMBLANK")) row.getCell(10).setBlank();
                    if (plate.equals("CUSTOMEND")) row.getCell(4).setBlank();
                }
                if (plate.equals("FORMULA")) row.createCell(12).setCellFormula("2+3");
                if (plate.equals("MONEY")) row.getCell(11).setCellValue("12.567");
                if (plate.equals("TIME")) row.getCell(3).setCellValue("2027-02-29");
                if (plate.equals("TYPE")) row.getCell(1).setCellValue("未知车辆");
            }
            book.write(out);
            return new MockMultipartFile("file","monthly.xlsx","application/octet-stream",out.toByteArray());
        }
    }

    @Test void packagePricesAndCalendar() {
        assertThrows(ServiceException.class,()->rates.list(4));
        assertEquals(1,rates.list(2).size());
        var start = Instant.parse("2028-01-30T16:00:00Z");
        rates.save(new MonthlyRateService.Prices(2,5,10001L,27800L,52000L,98000L));
        assertEquals(27800L,rates.list(2).getFirst().quarterCents());
        assertNull(rates.list(3).getFirst().monthCents());
        var selection = new MonthlyRateService.Selection(2,5,1,2,start);
        var quote = rates.quote(selection);
        assertEquals(20002L,quote.dueCents());
        assertEquals(Instant.parse("2028-02-28T16:00:00Z").toEpochMilli(),quote.endsAtMillis());
        assertEquals(55600,rates.quote(new MonthlyRateService.Selection(2,5,3,2,start)).dueCents());
        assertEquals(104000,rates.quote(new MonthlyRateService.Selection(2,5,6,2,start)).dueCents());
        assertEquals(196000,rates.quote(new MonthlyRateService.Selection(2,5,12,2,start)).dueCents());
        assertThrows(ServiceException.class,()->rates.quote(new MonthlyRateService.Selection(2,5,2,2,start)));
        var end = Instant.ofEpochMilli(quote.endsAtMillis());
        var plates = List.of("AA","BB","CC");
        assertThrows(ServiceException.class,()->service.saveMonthly(new MonthlyForm(null,2,plates,start,end,5L,
                "","",2,"","","",1L,0,"",1,0,null,null),false));
        long id = service.saveMonthly(new MonthlyForm(null,2,plates,start,end,5L,
                "","",2,"","","",20002L,0,"",1,0,null,null),false);
        rates.save(new MonthlyRateService.Prices(2,5,0L,null,null,null));
        assertEquals(0,rates.quote(selection).dueCents());
        service.saveMonthly(new MonthlyForm(id,2,plates,start,end,5L,"","",2,"","","",20002L,100,"修改",1,0,null,null),true);
        assertEquals(20002L,db.sql("SELECT due_cents FROM park_month_card").query(Long.class).single());
        rates.save(new MonthlyRateService.Prices(2,5,null,null,null,null));
        assertThrows(ServiceException.class,()->rates.quote(selection));
    }

    @Test void importQuarterly() throws IOException {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var importer = new MonthlyImportService(access,db,service,factory.getValidator(),rates);
            var upload = file(importer.template(2),"PACKAGE");
            assertEquals(1,importer.process(2,upload,true).errors().size());
            rates.save(new MonthlyRateService.Prices(2,5,null,26850L,null,null));
            assertEquals(1,importer.process(2,upload,false).imported());
            assertEquals(1,db.sql("SELECT COUNT(*) FROM park_month_card WHERE package_months=3 AND due_cents=53700 AND ends_at='2027-03-31 16:00:00'").query(Integer.class).single());
            var bytes = new MonthlyExportService(access,db).export(2,null);
            try (var book = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
                assertEquals("季套餐",book.getSheetAt(0).getRow(1).getCell(13).getStringCellValue());
            }
        }
    }

    @Test void excelPreviewAndCommit() throws IOException {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var importer = new MonthlyImportService(access,db,service,factory.getValidator(),rates);
            assertThrows(ServiceException.class,()->importer.template(4));
            var template = importer.template(2);
            var upload = file(template,"湘a12345，湘B23456","湘C22222");
            assertThrows(ServiceException.class,()->importer.process(4,upload,false));
            var preview = importer.process(2,upload,true);
            assertEquals(List.of(),preview.errors());
            assertEquals(3,preview.plateCount());
            assertEquals(0,db.sql("SELECT COUNT(*) FROM park_month_card").query(Integer.class).single());
            var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
            var result = tx.execute(status -> importer.process(2,upload,false));
            assertEquals(2,result.imported());
            assertEquals(3,db.sql("SELECT COUNT(*) FROM park_month_plate").query(Integer.class).single());
            assertEquals(2,db.sql("""
                    SELECT COUNT(*) FROM park_month_card WHERE vehicle_type_id=5 AND space_count=1
                      AND starts_at='2026-12-31 16:00:00' AND ends_at='2027-01-31 16:00:00'
                      AND due_cents=9999 AND paid_cents=8808 AND mobile='13800000000'
                    """).query(Integer.class).single());
            assertEquals(2,importer.process(2,upload,false).errors().size());
            rates.save(new MonthlyRateService.Prices(3,5,9999L,null,null,null));
            assertEquals(2,importer.process(3,upload,true).total());
            assertTrue(importer.process(3,upload,true).errors().isEmpty());
        }
    }

    @Test void exportAllAndFilteredMonthlyRows() throws IOException {
        rates.save(new MonthlyRateService.Prices(3,5,9999L,null,null,null));
        var exporter = new MonthlyExportService(access,db);
        assertThrows(ServiceException.class,()->exporter.export(4,null));
        assertThrows(ServiceException.class,()->exporter.export(2,null));
        for (int i=0;i<110;i++) service.saveMonthly(form(null,"TEST"+i),false);
        long removed = service.saveMonthly(form(null,"DELETED"),false);
        service.deleteMonthly(2,removed);
        service.saveMonthly(form(null,"湘A12345","湘B00001"),false);
        db.sql("UPDATE park_month_card SET starts_at='2027-01-01 01:15:00',ends_at='2027-02-01 01:15:00',remark='=1+2'").update();
        db.sql("UPDATE park_month_card SET project_id=3 WHERE plate_no='TEST0'").update();
        db.sql("UPDATE park_month_card SET tenant_id=2 WHERE plate_no='TEST1'").update();
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(exporter.export(2,null)))) {
            assertEquals(109,book.getSheetAt(0).getLastRowNum());
        }
        var bytes = exporter.export(2,"B00001");
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            var sheet = book.getSheetAt(0);
            assertEquals(1,sheet.getLastRowNum());
            var row = sheet.getRow(1);
            assertEquals("湘A12345\n湘B00001",row.getCell(0).getStringCellValue());
            assertEquals("固定月租",row.getCell(1).getStringCellValue());
            assertEquals(2,row.getCell(2).getNumericCellValue());
            assertEquals("2027-01-01 09:15:00",row.getCell(3).getStringCellValue());
            assertEquals("13800000000",row.getCell(8).getStringCellValue());
            assertEquals(199.98,row.getCell(10).getNumericCellValue());
            assertEquals(120.01,row.getCell(11).getNumericCellValue());
            assertEquals("=1+2",row.getCell(12).getStringCellValue());
            assertEquals("是",row.getCell(14).getStringCellValue());
        }
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var importer = new MonthlyImportService(access,db,service,factory.getValidator(),rates);
            var result = importer.process(3,new MockMultipartFile("file",bytes),true);
            assertTrue(result.errors().isEmpty());
            assertEquals(2,result.plateCount());
        }
    }

    @Test void reportBadRowsAndRollback() throws IOException {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var importer = new MonthlyImportService(access,db,service,factory.getValidator(),rates);
            var template = importer.template(2);
            assertEquals(1,importer.process(2,file(template,"MISSING"),true).errors().size());
            var bad = file(template,"AA,BB","bb","CC,CC","MONEY","TIME","TYPE","FORMULA","A");
            var result = importer.process(2,bad,false);
            assertEquals(List.of(3,4,5,6,7,8,9),result.errors().stream().map(MonthlyImportService.Issue::row).toList());
            assertEquals(0,result.imported());
            assertThrows(ServiceException.class,()->importer.process(2,new MockMultipartFile("file",template),false));
            assertThrows(ServiceException.class,()->importer.process(2,new MockMultipartFile("file",new byte[]{1,2}),false));
            var upload = file(template,"AA","BB");
            var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
            db.sql("ALTER TABLE park_month_plate ADD CHECK(plate_no <> 'BB')").update();
            assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                    () -> tx.execute(status -> importer.process(2,upload,false)));
            assertEquals(0,db.sql("SELECT COUNT(*) FROM park_month_card").query(Integer.class).single());
            assertEquals(0,db.sql("SELECT COUNT(*) FROM park_month_plate").query(Integer.class).single());
        }
    }

    private final MonthlyRenewalService renewals = new MonthlyRenewalService(access,ledger,rates,db);

    @Test void renewBeforeExpiryAndRejectStaleRequests() {
        long id = service.saveMonthly(form(null,"AA","BB","CC"),false);
        rates.save(new MonthlyRateService.Prices(2,5,9999L,26850L,null,null));
        var request = new MonthlyRenewalService.Request(2,id,0,3,53700L,50000L,null,null,"WECHAT");
        var preview = renewals.preview(request);
        assertFalse(preview.expired());
        assertEquals(form(null,"AA").endsAt().toEpochMilli(),preview.startsAtMillis());
        assertEquals(53700,preview.dueCents());
        assertThrows(ServiceException.class,()->renewals.renew(new MonthlyRenewalService.Request(2,id,0,3,1L,1L,null,null),8));
        assertThrows(ServiceException.class,()->renewals.preview(new MonthlyRenewalService.Request(3,id,0,3,null,null,null,null)));
        assertThrows(ServiceException.class,()->renewals.preview(new MonthlyRenewalService.Request(4,id,0,3,null,null,null,null)));
        assertThrows(ServiceException.class,()->renewals.preview(new MonthlyRenewalService.Request(2,id,0,12,null,null,null,null)));
        assertEquals(preview,renewals.renew(request,8));
        assertEquals("MONTHLY",ledger.vehicleType(1,2,"CC",now));
        assertEquals("MONTHLY",ledger.vehicleType(1,2,"BB",Instant.ofEpochMilli(preview.startsAtMillis()+1000)));
        assertEquals("TEMPORARY",ledger.vehicleType(1,2,"AA",Instant.ofEpochMilli(preview.endsAtMillis())));
        assertEquals(1,db.sql("SELECT COUNT(*) FROM park_month_renewal WHERE payment_method='WECHAT' AND previous_paid=12001 AND paid_cents=50000 AND package_months=3").query(Integer.class).single());
        assertThrows(ServiceException.class,()->renewals.renew(request,8));
        assertThrows(ServiceException.class,()->service.saveMonthly(form(id,"AA"),true));
        var next = renewals.renew(new MonthlyRenewalService.Request(2,id,1,1,19998L,19998L,null,null),8);
        assertEquals(preview.endsAtMillis(),next.startsAtMillis());
    }

    @Test void expiredRenewalStartsAtConfirmationAndLeavesGap() {
        long id = service.saveMonthly(form(null,"AA"),false);
        db.sql("UPDATE park_month_card SET starts_at='2020-01-01',ends_at='2020-02-01',package_months=NULL").update();
        var before = Instant.now().toEpochMilli();
        var result = renewals.renew(new MonthlyRenewalService.Request(2,id,0,1,19998L,19998L,null,null),8);
        assertTrue(result.expired());
        assertTrue(result.startsAtMillis()>=before && result.startsAtMillis()<=Instant.now().toEpochMilli());
        assertEquals("TEMPORARY",ledger.vehicleType(1,2,"AA",Instant.ofEpochMilli(result.startsAtMillis()-1)));
        assertEquals("MONTHLY",ledger.vehicleType(1,2,"AA",Instant.ofEpochMilli(result.startsAtMillis())));
        assertEquals(1,db.sql("SELECT package_months FROM park_month_card").query(Integer.class).single());
    }

    @Test void missingPackageAndOverlappingRenewal() {
        var old = form(null,"AA");
        assertThrows(ServiceException.class,()->service.saveMonthly(new MonthlyForm(null,2,List.of("AA"),
                old.startsAt(),old.endsAt(),5L,"","",2,"","","",19998L,0,"",null,0,null,null),false));
        long id = service.saveMonthly(form(null,"AA","BB"),false);
        var next = rates.quote(new MonthlyRateService.Selection(2,5,1,1,old.endsAt()));
        service.saveMonthly(new MonthlyForm(null,2,List.of("BB"),old.endsAt(),Instant.ofEpochMilli(next.endsAtMillis()),
                5L,"","",1,"","","",9999L,0,"",1,0,null,null),false);
        assertThrows(ServiceException.class,()->renewals.renew(new MonthlyRenewalService.Request(2,id,0,1,19998L,0L,null,null),8));
        assertEquals(0,db.sql("SELECT COUNT(*) FROM park_month_renewal").query(Integer.class).single());
    }

    @Test void bindLegacyWithoutChangingDatesOrPrice() {
        long id = service.saveMonthly(form(null,"AA"),false);
        db.sql("UPDATE park_month_card SET package_months=NULL,due_cents=5678").update();
        var old = form(id,"AA");
        service.saveMonthly(new MonthlyForm(id,2,List.of("AA"),old.startsAt(),old.endsAt(),5L,
                "","",2,"","","",5678L,0,"",1,0,null,null),true);
        assertEquals(1,db.sql("SELECT COUNT(*) FROM park_month_card WHERE package_months=1 AND due_cents=5678 AND revision=1").query(Integer.class).single());
    }

    @Test void historyUsesRenewalSnapshotAndLocalTime() throws IOException {
        var history = new MonthlyRenewalHistory(access,db);
        long id = service.saveMonthly(form(null,"湘A11111","湘B22222"),false);
        renewals.renew(new MonthlyRenewalService.Request(2,id,0,1,19998L,12345L,null,null),8);
        service.deleteMonthly(2,id);
        db.sql("UPDATE park_month_renewal SET created_at='2026-12-20 15:59:59.999'").update();
        var filter = new MonthlyRenewalHistory.Filter(2,"b222","2026-12-20 23:59:59","2026-12-20 23:59:59");
        var result = history.page(filter,new PageParam());
        assertEquals(1L,result.getTotal());
        var record = result.getList().get(0);
        assertEquals("2026-12-20 23:59:59",record.createdAt());
        assertEquals("湘A11111,湘B22222",record.plateNo());
        assertEquals(12345L,record.paidCents());
        var later = new MonthlyRenewalHistory.Filter(2,null,"2026-12-21 00:00:00",null);
        assertEquals(0L,history.page(later,new PageParam()).getTotal());
        assertThrows(ServiceException.class,()->history.export(later));
        assertThrows(ServiceException.class,()->history.export(new MonthlyRenewalHistory.Filter(4,null,null,null)));
        assertThrows(ServiceException.class,()->history.page(new MonthlyRenewalHistory.Filter(2,null,later.from(),filter.to()),new PageParam()));
        var bytes = history.export(filter);
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            var row = book.getSheetAt(0).getRow(1);
            assertEquals("湘A11111\n湘B22222",row.getCell(0).getStringCellValue());
            assertEquals(record.createdAt(),row.getCell(1).getStringCellValue());
            assertEquals(record.previousStart(),row.getCell(7).getStringCellValue());
            assertEquals(record.previousEnd(),row.getCell(8).getStringCellValue());
            assertEquals("月套餐",row.getCell(2).getStringCellValue());
            assertEquals(199.98,row.getCell(5).getNumericCellValue());
            assertEquals(123.45,row.getCell(6).getNumericCellValue());
        }
        if (System.getProperty("parking.history.sample")!=null)
            java.nio.file.Files.write(java.nio.file.Path.of(System.getProperty("parking.history.sample")),bytes);
    }

    @Test void historyExportIncludesAllPagesInScope() throws IOException {
        var history = new MonthlyRenewalHistory(access,db);
        for (int i=0;i<15;i++) {
            db.sql("""
                    INSERT INTO park_month_renewal(tenant_id,project_id,plate_no,package_months,created_at,previous_start,previous_end,starts_at,ends_at)
                    VALUES(?,?,?,3,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                    """).params(i==13?9:1,i==14?3:2,"湘A"+i).update();
        }
        var filter = new MonthlyRenewalHistory.Filter(2,null,null,null);
        var first = history.page(filter,new PageParam());
        assertEquals(13L,first.getTotal());
        assertEquals(10,first.getList().size());
        assertEquals("湘A12",first.getList().get(0).plateNo());
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(history.export(filter)))) {
            assertEquals(13,book.getSheetAt(0).getLastRowNum());
            assertEquals("湘A0",book.getSheetAt(0).getRow(13).getCell(0).getStringCellValue());
        }
    }

    @Test void customTermUsesOneTotalAndManualEnd() throws IOException {
        rates.save(new MonthlyRateService.Prices(2,5,null,null,null,null));
        var end = now.plusSeconds(123456);
        var plates = List.of("AA","BB","CC");
        long id = service.saveMonthly(new MonthlyForm(null,2,plates,now,end,5L,"","",2,"","","",12345L,0,"",0,0,null,null),false);
        var edited = end.plusSeconds(500);
        service.saveMonthly(new MonthlyForm(id,2,plates,now,edited,5L,"","",3,"","","",12345L,0,"",0,0,null,null),true);
        var next = edited.plusSeconds(777777);
        assertThrows(ServiceException.class,()->renewals.preview(new MonthlyRenewalService.Request(2,id,1,0,1L,1L,edited,null)));
        assertThrows(ServiceException.class,()->renewals.preview(new MonthlyRenewalService.Request(2,id,1,0,null,1L,next,null)));
        assertThrows(ServiceException.class,()->renewals.preview(new MonthlyRenewalService.Request(2,id,1,0,1L,1L,null,null)));
        var request = new MonthlyRenewalService.Request(2,id,1,0,23456L,12345L,next,null);
        var quote = renewals.preview(request);
        assertEquals(edited.toEpochMilli(),quote.startsAtMillis());
        assertEquals(next.toEpochMilli(),quote.endsAtMillis());
        assertEquals(23456L,quote.dueCents());
        assertNull(quote.unitCents());
        assertEquals(quote,renewals.renew(request,8));
        assertThrows(ServiceException.class,()->renewals.renew(request,8));
        assertEquals(1,db.sql("SELECT COUNT(*) FROM park_month_renewal WHERE previous_due=12345 AND unit_cents IS NULL AND due_cents=23456 AND package_months=0").query(Integer.class).single());
        var history = new MonthlyRenewalHistory(access,db);
        var filter = new MonthlyRenewalHistory.Filter(2,"BB",null,null);
        assertEquals("自定义",history.page(filter,new PageParam()).getList().getFirst().packageName());
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(history.export(filter)))) {
            var row = book.getSheetAt(0).getRow(1);
            assertNull(row.getCell(4));
            assertEquals(234.56,row.getCell(5).getNumericCellValue());
        }
    }

    @Test void customImportRequiresEndAndTotal() throws IOException {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var importer = new MonthlyImportService(access,db,service,factory.getValidator(),rates);
            var template = importer.template(2);
            assertEquals(2,importer.process(2,file(template,"CUSTOMBLANK","CUSTOMEND"),true).errors().size());
            assertEquals(1,importer.process(2,file(template,"CUSTOM"),false).imported());
            assertEquals(1,db.sql("SELECT COUNT(*) FROM park_month_card WHERE package_months=0 AND due_cents=9999 AND ends_at='2027-02-13 04:30:00'").query(Integer.class).single());
            try (var book = new XSSFWorkbook(new ByteArrayInputStream(new MonthlyExportService(access,db).export(2,null)))) {
                assertEquals("自定义",book.getSheetAt(0).getRow(1).getCell(13).getStringCellValue());
            }
        }
    }

    @Test void expiredCustomCanBeFreeAndRequiresMonthlyType() {
        var end = now.plusSeconds(86400);
        long id = service.saveMonthly(form(null,"AA"),false);
        db.sql("UPDATE park_month_card SET starts_at='2020-01-01',ends_at='2020-02-01'").update();
        var request = new MonthlyRenewalService.Request(2,id,0,0,0L,0L,end,null);
        var result = renewals.renew(request,8);
        assertTrue(result.expired());
        assertTrue(result.startsAtMillis()>=now.toEpochMilli());
        assertEquals(end.toEpochMilli(),result.endsAtMillis());
        db.sql("UPDATE park_vehicle_type SET category='FREE'").update();
        assertThrows(ServiceException.class,()->service.saveMonthly(new MonthlyForm(null,2,List.of("BB"),
                now,end,5L,"","",1,"","","",0L,0,"",0,0,null,null),false));
        assertThrows(ServiceException.class,()->renewals.preview(new MonthlyRenewalService.Request(
                2,id,1,0,0L,0L,end.plusSeconds(60),null)));
    }

    @Test void editCustomDatesAfterRenewalWithoutRewritingHistory() {
        long id = service.saveMonthly(form(null,"AA","BB"),false);
        var renewal = renewals.renew(new MonthlyRenewalService.Request(2,id,0,1,19998L,19998L,null,null),8);
        var start = now.minusSeconds(86400);
        var end = now.plusSeconds(86400);
        var plates = List.of("AA","BB");
        assertThrows(ServiceException.class,()->service.saveMonthly(new MonthlyForm(id,2,plates,start,end,5L,
                "","",2,"","","",12345L,0,"",1,1,null,null),true));
        assertThrows(ServiceException.class,()->service.saveMonthly(new MonthlyForm(id,2,plates,end,start,5L,
                "","",2,"","","",12345L,0,"",0,1,null,null),true));
        service.saveMonthly(new MonthlyForm(id,2,plates,start,end,5L,"","",2,"","","",12345L,0,"",0,1,null,null),true);
        assertEquals(1,db.sql("""
                SELECT COUNT(*) FROM park_month_card WHERE starts_at=? AND ends_at=? AND renewal_start IS NULL
                  AND package_months=0 AND due_cents=12345 AND revision=2
                """).params(ParkingLedger.utc(start),ParkingLedger.utc(end)).query(Integer.class).single());
        assertEquals(1,db.sql("SELECT COUNT(*) FROM park_month_renewal WHERE starts_at=? AND ends_at=?")
                .params(ParkingLedger.utc(Instant.ofEpochMilli(renewal.startsAtMillis())),
                        ParkingLedger.utc(Instant.ofEpochMilli(renewal.endsAtMillis()))).query(Integer.class).single());
    }

    @Test void customRenewalReplacesDatesAndPreservesPreviousTerm() {
        var old = form(null,"AA","BB");
        long id = service.saveMonthly(old,false);
        var start = now.plusSeconds(86400);
        var end = start.plusSeconds(3600);
        var request = new MonthlyRenewalService.Request(2,id,0,0,101L,100L,end,start);
        var result = renewals.preview(request);
        assertEquals(start.toEpochMilli(),result.startsAtMillis());
        assertEquals(end.toEpochMilli(),result.endsAtMillis());
        assertThrows(ServiceException.class,()->renewals.renew(
                new MonthlyRenewalService.Request(2,id,0,0,101L,100L,start,start),8));
        assertEquals(result,renewals.renew(request,8));
        assertEquals(1,db.sql("""
                SELECT COUNT(*) FROM park_month_renewal WHERE previous_start=? AND previous_end=?
                  AND starts_at=? AND ends_at=? AND due_cents=101
                """).params(ParkingLedger.utc(old.startsAt()),ParkingLedger.utc(old.endsAt()),
                        ParkingLedger.utc(start),ParkingLedger.utc(end)).query(Integer.class).single());
        assertEquals("TEMPORARY",ledger.vehicleType(1,2,"AA",now));
        assertEquals("MONTHLY",ledger.vehicleType(1,2,"BB",start));
        assertEquals("TEMPORARY",ledger.vehicleType(1,2,"BB",end));
    }

    @Test void monthlyExpiryBoundaries() {
        var boundary = now.plusSeconds(30L*86400);
        for (var end : List.of(now,boundary,boundary.plusMillis(1))) {
            db.sql("INSERT INTO park_month_card(tenant_id,project_id,ends_at) VALUES (1,2,?)")
                    .param(ParkingLedger.utc(end)).update();
        }
        int id = 0;
        for (String status : List.of("EXPIRED","EXPIRING","NORMAL")) {
            var params = new java.util.HashMap<String,Object>();
            var filter = new MonthlyFilter(null,null,null,null,status);
            var sql = "SELECT id, "+MonthlyFilter.STATUS+" FROM park_month_card WHERE project_id=2"
                    +filter.conditions(null,java.time.ZoneOffset.UTC,now,params);
            var row = db.sql(sql).params(params).query().singleRow();
            assertEquals((long)++id,row.get("id"));
            assertEquals(status,row.get("expiryStatus"));
        }
    }

    @Test void combinedMonthlyFiltersMatchExport() throws IOException {
        var reads = new ParkingReadService(db,access);
        service.saveMonthly(form(null,"湘A12345","湘B00001"),false);
        service.saveMonthly(form(null,"湘A12346"),false);
        service.saveMonthly(form(null,"湘A12347"),false);
        db.sql("UPDATE park_month_card SET ends_at='2020-05-01 15:59:59.999',owner_name='张小明',mobile='13812345678'").update();
        db.sql("UPDATE park_month_card SET owner_name='李四' WHERE plate_no='湘A12346'").update();
        db.sql("UPDATE park_month_card SET mobile='13900000000' WHERE plate_no='湘A12347'").update();
        var filter = new MonthlyFilter("小明","1234","2020-05-01 23:59:59","2020-05-01 23:59:59","EXPIRED");
        var page = reads.page("vehicle/monthly",2,new PageParam(),null,filter);
        assertEquals(1L,page.getTotal());
        assertEquals("EXPIRED",page.getList().getFirst().get("expiryStatus"));
        assertEquals("湘A12345,湘B00001",page.getList().getFirst().get("plateNo"));
        assertEquals(0L,reads.page("vehicle/monthly",2,new PageParam(),"B00001",
                new MonthlyFilter(null,null,"2020-05-02 00:00:00",null,null)).getTotal());
        assertThrows(ServiceException.class,()->reads.page("vehicle/monthly",2,new PageParam(),null,
                new MonthlyFilter(null,null,"2020-05-02 00:00:00",filter.expiresTo(),null)));
        assertThrows(ServiceException.class,()->reads.page("vehicle/monthly",2,new PageParam(),null,
                new MonthlyFilter(null,null,null,null,"BAD")));
        var exporter = new MonthlyExportService(access,db);
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(exporter.export(2,null,filter)))) {
            var sheet = book.getSheetAt(0);
            assertEquals(1,sheet.getLastRowNum());
            assertEquals("湘A12345\n湘B00001",sheet.getRow(1).getCell(0).getStringCellValue());
        }
        assertThrows(ServiceException.class,()->exporter.export(2,"12346",filter));
    }
}
