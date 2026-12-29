package cn.iocoder.yudao.module.parking.session.controller.admin;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.session.service.ParkingSessionService;
import jakarta.annotation.security.PermitAll;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class UnplatedController {
    private final ParkingSessionService sessions;
    private final cn.iocoder.yudao.module.parking.payment.WechatSettings settings;
    private final cn.iocoder.yudao.module.parking.payment.ScanPaymentService payments;

    public record Request(@Pattern(regexp="[a-f0-9]{32}") String token,
                          @Pattern(regexp="[a-f0-9]{32}") String lane,
                          @NotNull @Pattern(regexp="[a-f0-9]{64}") String browser,
                          @Pattern(regexp="[a-f0-9]{32}") String state,
                          @Pattern(regexp="[a-zA-Z0-9_-]{1,256}") String code) {}

    public record Response(String authorizeUrl,boolean test,ParkingSessionService.Binding binding,String ticket) {}

    @cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog(requestEnable=false,responseEnable=false)
    @PermitAll
    @PostMapping("/parking/unplated/bind")
    public CommonResult<Response> bind(@RequestBody @Valid Request request) {
        if ((request.token()==null)==(request.lane()==null)) throw CatalogErrors.invalid("请扫描有效的车道二维码");
        boolean dynamic=request.token()!=null;
        String target=dynamic?"scan:"+request.token():"lane:"+request.lane();
        var owner=settings.identity(request.token(),request.lane()).resolve(target,request.browser(),request.state(),request.code());
        if (owner.authorizeUrl()!=null) return CommonResult.success(new Response(owner.authorizeUrl(),false,null,null));
        var result=dynamic ? sessions.bind(request.token(),owner.identity()) : sessions.scanExit(request.lane(),owner.identity());
        var ticket=payments.offer(request.token(),request.lane(),owner.identity(),result);
        return CommonResult.success(new Response(null,owner.test(),result,ticket));
    }

    public record Ticket(@NotNull @Pattern(regexp="[a-f0-9]{32}") String ticket) {}

    @PermitAll
    @cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog(enable=false)
    @PostMapping("/parking/unplated/pay")
    public CommonResult<java.util.Map<String,String>> pay(@RequestBody @Valid Ticket request) {
        return CommonResult.success(payments.pay(request.ticket()));
    }

    @PermitAll
    @cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog(enable=false)
    @PostMapping("/parking/unplated/status")
    public CommonResult<String> status(@RequestBody @Valid Ticket request) {
        return CommonResult.success(payments.status(request.ticket()));
    }

    @PermitAll
    @cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog(enable=false)
    @PostMapping("/parking/unplated/notify")
    public org.springframework.http.ResponseEntity<Void> notify(@RequestParam(required=false) Long projectId,
            @RequestHeader("Wechatpay-Serial") String serial,
            @RequestHeader("Wechatpay-Timestamp") String timestamp,@RequestHeader("Wechatpay-Nonce") String nonce,
            @RequestHeader("Wechatpay-Signature") String signature,@RequestBody String body) {
        try {
            payments.notify(projectId,serial,timestamp,nonce,signature,body);
            return org.springframework.http.ResponseEntity.noContent().build();
        } catch (RuntimeException e) {
            return org.springframework.http.ResponseEntity.status(500).build();
        }
    }
}
