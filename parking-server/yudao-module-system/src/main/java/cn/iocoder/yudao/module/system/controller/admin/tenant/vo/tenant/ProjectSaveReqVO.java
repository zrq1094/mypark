package cn.iocoder.yudao.module.system.controller.admin.tenant.vo.tenant;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ProjectSaveReqVO {
    private Long id;
    @NotBlank(message = "请输入项目名称")
    @Size(max = 30)
    private String name;
    @NotBlank(message = "请输入项目联系人")
    @Size(max = 30)
    private String contactName;
    @Size(max = 32)
    private String contactMobile;
    @Size(max = 255)
    private String address;
}
