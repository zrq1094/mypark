package cn.iocoder.yudao.module.parking.b30.controller.admin;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.parking.b30.B30QueryService;
import cn.iocoder.yudao.module.parkingdevice.b30.B30MqttClient;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/parking/b30")
@RequiredArgsConstructor
@Tag(name = "B30 停车系统 MQTT 查询")
public class B30QueryController {
    private final B30QueryService queries;

    @PostMapping("/query/{route}")
    @ApiAccessLog(requestEnable = false)
    public CommonResult<B30MqttClient.Reply> query(@PathVariable String route, @RequestParam @Positive long projectId,
            @RequestBody(required = false) ObjectNode data) {
        return success(queries.query(projectId, route, data));
    }
}
