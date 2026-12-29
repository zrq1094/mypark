package cn.iocoder.yudao.module.parking.vehicle;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.vehicle.VehicleTypeService.Form;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class VehicleTypeServiceTest {
    @Test
    void mappingsAndConstraints() {
        assertEquals(List.of(3651,3650,3649,3648,3652,3653,3654,3655,3661,3662,3663,3664,3656,3657,3658,3660),
                VehicleTypeService.CATEGORIES.stream().flatMap(c -> c.codes().stream()).toList());
        for (var c : VehicleTypeService.CATEGORIES) {
            for (var code : c.codes()) VehicleTypeService.validate(new Form(null,"示例",c.key(),code,"","","",List.of()));
        }
        assertThrows(ServiceException.class, () -> VehicleTypeService.validate(new Form(null,"示例","FREE",3652,"","","",List.of())));
        assertThrows(ServiceException.class, () -> VehicleTypeService.validate(new Form(null,"示例","FREE",3657,"","","",List.of())));
    }

    @Test
    void manageAndProtectAssignments() {
        JdbcClient db = JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:types;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.sql("""
                CREATE TABLE park_vehicle_type(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_id BIGINT,name VARCHAR(64),
                  category VARCHAR(16),type_code INT,display_name VARCHAR(32),entry_voice VARCHAR(16),exit_voice VARCHAR(16),deleted INT DEFAULT 0)
                """).update();
        db.sql("CREATE TABLE park_lane(id BIGINT,tenant_id BIGINT,project_id BIGINT,deleted INT)").update();
        db.sql("CREATE TABLE park_lane_gate_rule(lane_id BIGINT,tenant_id BIGINT,project_id BIGINT,vehicle_type_id BIGINT)").update();
        db.sql("CREATE TABLE park_month_rate(project_id BIGINT,tenant_id BIGINT,vehicle_type_id BIGINT)").update();
        db.sql("CREATE TABLE park_month_card(id BIGINT,tenant_id BIGINT,vehicle_type_id BIGINT,deleted INT)").update();
        db.sql("CREATE TABLE park_vehicle(id BIGINT,tenant_id BIGINT,vehicle_type_id BIGINT)").update();
        db.sql("CREATE TABLE park_vehicle_type_fee(tenant_id BIGINT,project_id BIGINT,vehicle_type_id BIGINT,rule_id BIGINT,PRIMARY KEY(tenant_id,project_id,vehicle_type_id))").update();
        db.sql("CREATE TABLE park_project(id BIGINT,tenant_id BIGINT,name VARCHAR,deleted INT)").update();
        db.sql("CREATE TABLE park_fee_rule(id BIGINT,tenant_id BIGINT,project_id BIGINT,name VARCHAR,enabled INT)").update();
        db.sql("INSERT INTO park_project VALUES(8,1,'A',0),(9,1,'B',0)").update();
        db.sql("INSERT INTO park_fee_rule VALUES(77,1,8,'标准',1),(78,1,9,'其他',1)").update();
        ProjectAccess access = mock(ProjectAccess.class);
        when(access.current()).thenReturn(new ProjectAccess.Scope(1,true, Set.of()));
        var service = new VehicleTypeService(access,db);
        long id = service.save(new Form(null,"月租测试","MONTHLY",3655,"业主车","欢迎回家","一路平安",List.of()),false);
        assertEquals("欢迎回家",service.list().items().get(0).entryVoice());
        assertEquals("一路平安",service.list().items().get(0).exitVoice());
        assertEquals(3655,service.list().items().get(0).typeCode());
        service.save(new Form(id,"新名称","MONTHLY",3664,"","","",List.of()),true);
        assertEquals("",service.list().items().get(0).entryVoice());
        assertEquals("新名称",service.list().items().get(0).name());
        service.save(new Form(id,"新名称","MONTHLY",3664,"","","",List.of(new VehicleTypeService.Binding(8,77L))),true);
        assertEquals(77L,service.feeOptions().bindings().get(0).ruleId());
        when(access.current()).thenReturn(new ProjectAccess.Scope(1,false,Set.of(8L)));
        assertEquals(1,service.feeOptions().rates().size());
        assertThrows(ServiceException.class, () -> service.save(new Form(id,"新名称","MONTHLY",3664,"","","",List.of(new VehicleTypeService.Binding(8,78L))),true));
        assertThrows(ServiceException.class, () -> service.save(new Form(id,"新名称","MONTHLY",3664,"","","",List.of(new VehicleTypeService.Binding(9,78L))),true));
        service.save(new Form(id,"新名称","MONTHLY",3664,"","","",List.of(new VehicleTypeService.Binding(8,null))),true);
        assertTrue(service.feeOptions().bindings().isEmpty());
        when(access.current()).thenReturn(new ProjectAccess.Scope(2,true, Set.of()));
        assertTrue(service.list().items().isEmpty());
        assertThrows(ServiceException.class, () -> service.delete(id));
        when(access.current()).thenReturn(new ProjectAccess.Scope(1,true, Set.of()));
        db.sql("INSERT INTO park_vehicle VALUES(1,1,?)").param(id).update();
        assertThrows(ServiceException.class, () -> service.delete(id));
        assertThrows(ServiceException.class, () -> service.save(new Form(id,"修改","FREE",3656,"","","",List.of()),true));
        db.sql("DELETE FROM park_vehicle WHERE id=1").update();
        service.delete(id);
        assertTrue(service.list().items().isEmpty());
    }
}
