package cn.iocoder.yudao.module.system.controller.admin.tenant.vo.tenant;

import lombok.Data;
import org.apache.fesod.sheet.annotation.ExcelIgnoreUnannotated;
import org.apache.fesod.sheet.annotation.ExcelProperty;

@Data
@ExcelIgnoreUnannotated
public class TenantRespVO {
    private Long id;
    @ExcelProperty("项目名称")
    private String name;
    @ExcelProperty("项目联系人")
    private String contactName;
    @ExcelProperty("联系人电话")
    private String contactMobile;
    @ExcelProperty("项目地址")
    private String address;
}
