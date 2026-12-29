package cn.iocoder.yudao.module.parking.session.service;

import cn.iocoder.yudao.module.parking.image.ParkingImageService;
import cn.iocoder.yudao.module.parking.authorization.service.ProjectAccess;
import cn.iocoder.yudao.module.parking.catalog.enums.CatalogErrors;
import cn.iocoder.yudao.module.parking.catalog.service.ProjectSettingsService.Settings;
import cn.iocoder.yudao.framework.security.core.util.SecurityFrameworkUtils;
import cn.iocoder.yudao.module.parking.session.service.LaneGateRules.Mode;
import cn.iocoder.yudao.module.parking.billing.BillingEngine;
import cn.iocoder.yudao.module.parking.billing.FeeRule;
import cn.iocoder.yudao.module.parking.monitor.realtime.ParkingSignal;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger.Order;
import cn.iocoder.yudao.module.parking.session.dal.ParkingLedger.Visit;
import cn.iocoder.yudao.module.parkingdevice.core.driver.ProtocolException;
import cn.iocoder.yudao.module.parkingdevice.core.model.CommandType;
import cn.iocoder.yudao.module.parkingdevice.core.model.DeviceEvent;
import cn.iocoder.yudao.module.parkingdevice.core.model.EventType;
import cn.iocoder.yudao.module.parkingdevice.dal.DeviceStore;
import cn.iocoder.yudao.module.parkingdevice.service.DeviceCommandService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class ParkingSessionService {
    private static final String REGION = "[京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼]";
    // Match the entire plate. A bare prefix, suffix or OCR fragment never grants an exemption.
    private static final Pattern SERVICE_PLATE = Pattern.compile(
            REGION + "-?[A-Z][0-9A-D][0-9]{3}警|京-?AO[0-9]{3}警"
            + "|WJ-?" + REGION + "?[0-9]{4}[0-9XBTSHJD]"
            + "|[VPHKBCGJLNS][A-Z]-?[0-9]{5}");

    private static final Pattern PLATE = Pattern.compile("[\\p{L}\\p{N}-]{2,24}");
    private final ParkingLedger ledger;
    private final ProjectAccess access;
    private final LaneGateRules rules;
    private final ParkingImageService images;
    private final BillingEngine billing;
    private final DeviceStore devices;
    private final DeviceCommandService commands;
    private final ObjectMapper json;
    private final ApplicationEventPublisher events;

    @EventListener
    @Transactional
    public void onDeviceEvent(DeviceEvent event) {
        if (event.eventType() == EventType.COMMAND_REPLY) {
            var d=event.device();
            if (d.supportedCamera()) {
                Long area=ledger.innerArea(d.tenantId(),d.projectId(),d.laneId()).orElse(null);
                if (area!=null) {
                    ledger.lockProject(d.tenantId(),d.projectId());
                    if (ledger.confirmInner(event,area,event.eventId(),true))
                        notice(event,"ENTRY".equals(d.direction())?"VEHICLE_ENTERED":"VEHICLE_EXITED");
                    return;
                }
            }
            if (event.device().supportedCamera() && "EXIT".equals(event.device().direction()))
                ledger.lockProject(event.device().tenantId(),event.device().projectId());
            if (event.device().supportedCamera() && "ENTRY".equals(event.device().direction())
                    && ledger.confirmEntryOnOpen(event)) {
                notice(event, "VEHICLE_ENTERED");
            } else if (event.device().supportedCamera() && "EXIT".equals(event.device().direction())
                    && ledger.confirmExitOnOpen(event)) {
                ledger.promoteOnReply(event);
                notice(event, "VEHICLE_EXITED");
            }
            return;
        }
        if (event.eventType()==EventType.GATE_STATUS && "QY".equals(event.device().brand())) {
            ledger.qianyiPassage(event).ifPresent(passage -> process(passage,null));
            return;
        }
        if (event.eventType()==EventType.PLATE_RECOGNITION && !event.historical()
                && event.plateNo()!=null && PLATE.matcher(event.plateNo()).matches()
                && !event.occurredAt().isBefore(Instant.now().minusSeconds(25))
                && ledger.lockProject(event.device().tenantId(),event.device().projectId()).isPresent()
                && ledger.repeated(event,event.plateNo())) return;
        process(event, null);
    }

    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();
    static String newPlate() {
        String alphabet="ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        while (true) {
            StringBuilder code=new StringBuilder();
            for (int i=0;i<8;i++) code.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
            if (code.chars().anyMatch(Character::isDigit) && code.chars().anyMatch(Character::isLetter))
                return code.append('无').toString();
        }
    }

    public record Binding(String plate,String direction,String decision,String source,Long dueCents,Long orderId,
                          String laneName,String scannedAt,String entryAt,String exitAt,Long durationSeconds,
                          boolean estimatedExit) {
        public Binding(String plate,String direction,String decision,String source,Long dueCents,Long orderId) {
            this(plate,direction,decision,source,dueCents,orderId,null,null,null,null,null,false);
        }
    }

    private Binding scanBinding(ParkingLedger.Scan scan,String plate,String decision) {
        if ("PAYMENT_REQUIRED".equals(decision)) {
            var bill=boundBill(ledger.active(scan.tenantId(),scan.projectId(),plate)
                    .orElseThrow(()->CatalogErrors.invalid("二维码已失效，请重新识别后扫码")));
            return exitBinding(scan.tenantId(),scan.projectId(),scan.laneId(),scan,bill);
        }
        var binding=new Binding(plate,scan.direction(),decision,"UNPLATED",null,null);
        if ("EXIT".equals(scan.direction()))
            return exitBinding(scan.tenantId(),scan.projectId(),scan.laneId(),scan,binding);
        return ledger.entryDetails(scan).map(d -> new Binding(plate,scan.direction(),decision,"UNPLATED",null,null,
                d.laneName(),displayTime(d.scanBoundAt(),d.timezone()),null,null,null,false)).orElse(binding);
    }

    private static String displayTime(java.time.LocalDateTime utc,String zone) {
        return utc==null ? null : utc.atZone(ZoneOffset.UTC).withZoneSameInstant(java.time.ZoneId.of(zone))
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
    }

    private Binding exitBinding(long tenant,long project,long lane,ParkingLedger.Scan scan,Binding bill) {
        if (!"UNPLATED".equals(bill.source())) return bill;
        var details=ledger.exitDetails(tenant,project,lane,bill.plate(),scan).orElse(null);
        if (details==null) return bill;
        return withExitDetails(bill,details,scan);
    }

    private Binding withExitDetails(Binding bill,ParkingLedger.ExitDetails details,ParkingLedger.Scan scan) {
        var end=details.exitAt();
        if (end==null) end=scan==null ? details.observedAt() : scan.occurredAt();
        boolean estimated=end==null;
        if (estimated) end=ParkingLedger.utc(Instant.now());
        var start=details.entryAt();
        Long seconds=start==null || end.isBefore(start) ? null : java.time.Duration.between(start,end).toSeconds();
        return new Binding(bill.plate(),bill.direction(),bill.decision(),bill.source(),bill.dueCents(),bill.orderId(),
                details.laneName(),null,displayTime(start,details.timezone()),displayTime(end,details.timezone()),
                seconds,estimated);
    }

    private Binding laneBill(long tenant,long project,long lane) {
        var bill=ledger.popupBill(tenant,project,lane)
                .orElseThrow(()->CatalogErrors.invalid("当前出口没有待缴费弹窗，请确认车道或联系岗亭"));
        var binding=new Binding(bill.plateNo(),"EXIT","PAYMENT_REQUIRED","LANE",bill.dueCents(),bill.orderId());
        var details=new ParkingLedger.ExitDetails(bill.laneName(),bill.timezone(),bill.entryAt(),null,bill.observedAt());
        return withExitDetails(binding,details,null);
    }

    private Binding boundBill(Visit visit) {
        return boundBill(visit,false);
    }

    private Binding boundBill(Visit visit,boolean createOrder) {
        var order=ledger.orderByVisit(visit).orElse(null);
        if (order!=null && "UNPAID".equals(order.status()) && order.dueCents()>=0)
            return new Binding(visit.plateNo(),"EXIT","PAYMENT_REQUIRED","UNPLATED",order.dueCents(),order.id());
        if (visit.entryAt()==null || "PENDING_ENTRY".equals(visit.status()))
            throw CatalogErrors.invalid("无牌车正在入场，请等待入场确认");
        var stays=ledger.stays(visit);
        if (InnerBilling.open(stays)!=null) throw CatalogErrors.invalid("请先从内场出口通行");
        Instant at=Instant.now();
        long tenant=visit.tenantId(),project=visit.projectId();
        String plate=visit.plateNo();
        if (!"TEMPORARY".equals(ledger.vehicleType(tenant,project,plate,at)))
            throw CatalogErrors.invalid("无牌车权益有变化，请联系岗亭");
        var rule=(visit.ruleVersionId()==null ? ledger.vehicleRule(tenant,project,plate,"TEMPORARY",at)
                : ledger.rule(tenant,project,visit.ruleVersionId()))
                .orElseThrow(()->CatalogErrors.invalid("请联系岗亭核对收费规则"));
        if (order!=null && "PAID".equals(order.status()) && order.paidAt()!=null
                && InnerBilling.outerGrace(stays,order) && billing.insideGrace(order.paidAt().toInstant(ZoneOffset.UTC),at,rule.graceSeconds()))
            return new Binding(plate,"EXIT","PAID","UNPLATED",0L,order.id());
        Instant start=chargeStart(tenant,project,plate,visit.entryAt().toInstant(ZoneOffset.UTC),at);
        var quote=InnerBilling.outer(billing,ledger,visit,rule,start,at,order,stays);
        // A reusable sign cannot authorize a gate or replace a different car's live popup.
        if (createOrder && quote.dueCents()>0 && "IN_PARK".equals(visit.status())) {
            ledger.due(visit,rule,quote.originalCents(),quote.discountCents(),quote.dueCents(),at);
            var created=ledger.orderByVisit(visit).orElseThrow(CatalogErrors::notFound);
            return new Binding(plate,"EXIT","PAYMENT_REQUIRED","UNPLATED",created.dueCents(),created.id());
        }
        return new Binding(plate,"EXIT","QUOTE","UNPLATED",quote.dueCents(),null);
    }

    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Binding scanExit(String key,String identity) {
        var lane=ledger.exitLane(key).orElseThrow(()->CatalogErrors.invalid("出口车道码已失效"));
        long tenant=lane.tenantId(),project=lane.projectId();
        ledger.lockProject(tenant,project).orElseThrow(CatalogErrors::notFound);
        var bill=currentBill(tenant,project,lane.laneId(),identity,false);
        return exitBinding(tenant,project,lane.laneId(),null,bill);
    }

    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public Binding currentBill(long tenant,long project,long laneId,String identity,boolean createOrder) {
        var plates=ledger.boundVehicles(tenant,project,cn.hutool.crypto.digest.DigestUtil.sha256Hex(identity));
        if (plates.isEmpty()) return laneBill(tenant,project,laneId);
        if (plates.size()!=1) throw CatalogErrors.invalid("关联了多辆在场车，请联系岗亭核对");
        return boundBill(ledger.active(tenant,project,plates.getFirst()).orElseThrow(CatalogErrors::notFound),createOrder);
    }

    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    public Binding bind(String token,String identity) {
        var invalid=CatalogErrors.invalid("二维码已失效，请重新识别后扫码");
        var initial=ledger.scan(token,false).orElseThrow(()->invalid);
        long tenant=initial.tenantId(), project=initial.projectId();
        ledger.lockProject(tenant,project).orElseThrow(()->invalid);
        var scan=ledger.scan(token,true).orElseThrow(()->invalid);
        String owner=cn.hutool.crypto.digest.DigestUtil.sha256Hex(identity);
        if (scan.scanOwner()!=null) {
            if (!owner.equals(scan.scanOwner())) throw invalid;
            return scanBinding(scan,scan.plateNo(),scan.scanDecision());
        }
        Instant at=scan.occurredAt().toInstant(ZoneOffset.UTC);
        if (at.isBefore(Instant.now().minusSeconds(25)) || at.isAfter(Instant.now().plusSeconds(3))
                || !ledger.latestScan(scan)) throw invalid;
        var device=devices.byId(scan.deviceId()).filter(d->d.liveGate() && d.online() && d.hasS100()
                && d.tenantId()==tenant && d.projectId()==project && d.laneId()==scan.laneId()
                && d.direction().equals(scan.direction()) && d.deviceSn().equals(scan.scanSerial())).orElseThrow(()->invalid);
        var active=ledger.boundVehicles(scan,owner);
        String plate;
        if ("ENTRY".equals(scan.direction())) {
            if (ledger.innerArea(tenant,project,scan.laneId()).isPresent()) {
                if (active.size()!=1) throw CatalogErrors.invalid("未找到唯一的外场入场记录");
                plate=active.getFirst();
            } else {
                if (!active.isEmpty()) throw CatalogErrors.invalid("当前身份已有在场无牌车，请联系岗亭核对");
                do { plate=newPlate(); } while (ledger.plateUsed(scan,plate));
            }
        } else {
            if ("EXIT".equals(scan.direction()) && active.isEmpty()) return laneBill(tenant,project,scan.laneId());
            if (!"EXIT".equals(scan.direction()) || active.size()!=1
                    || ledger.active(tenant,project,active.getFirst()).filter(v->v.entryAt()!=null).isEmpty())
                throw CatalogErrors.invalid("无牌车入场记录异常，请联系岗亭核对");
            plate=active.getFirst();
        }
        var event=new DeviceEvent(device,"scan-"+scan.id(),EventType.PLATE_RECOGNITION,at,false,
                json.createObjectNode().put("plateNo",plate).put("source","UNPLATED"));
        process(event,null,"TEMPORARY");
        String decision=ledger.decision(event);
        ledger.finishScan(scan,owner,plate,decision);
        notice(event,"PLATE_RECOGNIZED");
        return scanBinding(scan,plate,decision);
    }

    @Transactional
    public void approve(long project, long passageId) {
        var scope = access.current();
        scope.require(project);
        long tenant = scope.tenantId();
        ledger.lockProject(tenant, project).orElseThrow(CatalogErrors::notFound);
        var pending = rules.pending(tenant, project, passageId);
        var device = devices.byId(pending.deviceId()).filter(d -> d.tenantId() == tenant && d.projectId() == project
                && d.laneId() == pending.laneId() && (d.simulator() || d.liveGate()) && d.online())
                .orElseThrow(() -> CatalogErrors.invalid("请检查当前车道主相机绑定、在线状态和通信验证"));
        String eventId = "manual-" + java.util.UUID.randomUUID();
        var event = new DeviceEvent(device, eventId, EventType.PLATE_RECOGNITION, Instant.now(), false,
                json.createObjectNode().put("plateNo", pending.plateNo()));
        process(event, SecurityFrameworkUtils.getLoginUserId());
        rules.finish(tenant, project, passageId, eventId);
        notice(event, "MANUAL_APPROVED");
    }

    public java.util.List<ParkingLedger.EntryOption> entryOptions(long project) {
        var scope = access.current();
        scope.require(project);
        return ledger.entryOptions(scope.tenantId(), project);
    }

    @Transactional
    public long addEntry(long project, long area, Long lane, String plateNo, long entryAt, String remark) {
        var scope = access.current();
        scope.require(project);
        long tenant = scope.tenantId();
        long operator = SecurityFrameworkUtils.getLoginUserId();
        String plate = plateNo.strip().toUpperCase(java.util.Locale.ROOT);
        if (!PLATE.matcher(plate).matches()) throw CatalogErrors.invalid("请输入有效车牌号");
        Instant at = Instant.ofEpochMilli(entryAt);
        if (at.isAfter(Instant.now())) throw CatalogErrors.invalid("入场时间不能晚于当前时间");
        int capacity = ledger.lockProject(tenant, project).orElseThrow(CatalogErrors::notFound);
        if (ledger.entryOptions(tenant, project).stream().noneMatch(o -> o.areaId()==area
                && (lane==null || lane.equals(o.laneId()))))
            throw CatalogErrors.invalid("请选择本车场有效的停车区域和入口车道");
        var current = ledger.active(tenant,project,plate);
        if (current.isPresent() && InnerBilling.open(ledger.stays(current.get()))!=null)
            throw CatalogErrors.invalid("车辆尚未离开内场");
        if (current.isPresent() && !ledger.cancelUnbilledEntry(current.get()))
            throw CatalogErrors.invalid("该车已有在场或待处理订单，请先核对订单状态");
        if (ledger.conflictsWithEntry(tenant,project,plate,at))
            throw CatalogErrors.invalid("入场时间与已有进出记录重叠，请选择上次出场之后的时间");
        if (ledger.reservedSpaces(tenant,project)>=capacity) throw CatalogErrors.invalid("车位已满");
        String type = ledger.vehicleType(tenant,project,plate,at);
        if ("BLACKLIST".equals(type)) throw CatalogErrors.invalid("黑名单车辆不能新增入场");
        if ("MONTHLY".equals(type) && ledger.restrictedArea(tenant,project,plate,at,area,lane))
            throw CatalogErrors.invalid("该月租车辆无此停车区域权限");
        boolean overflow = "MONTHLY".equals(type) && ledger.monthlyFull(tenant,project,plate,at);
        String strategy = overflow ? ledger.settings(tenant,project).overflowMode() : null;
        if ("DENY".equals(strategy)) throw CatalogErrors.invalid("该月租卡车位已满，超额车辆禁止入场");
        if (overflow) type = "TEMPORARY";
        var rule = overflow ? ledger.overflowRule(tenant,project,at) : ledger.vehicleRule(tenant,project,plate,type,at);
        if ("TEMPORARY".equals(type) && rule.isEmpty())
            throw CatalogErrors.invalid("所选入场时间没有适用的收费规则");
        long id = ledger.addEntry(tenant,project,area,lane,plate,at,type,rule.map(FeeRule::version).orElse(null),
                overflow,operator,Objects.toString(remark,"").strip());
        if ("SMART".equals(strategy)) ledger.queueSmart(tenant,project,plate,at,id);
        events.publishEvent(new ParkingSignal("VEHICLE_ENTERED",tenant,project,lane,false));
        return id;
    }

    @Transactional
    public String manualPlate(long project, long lane, long deviceId, String direction,
                              String plate, String expectedType, String remark) {
        var scope = access.current();
        scope.require(project);
        long tenant = scope.tenantId();
        long operator = SecurityFrameworkUtils.getLoginUserId();
        ledger.lockProject(tenant, project).orElseThrow(CatalogErrors::notFound);
        var device = devices.byId(deviceId).filter(d -> d.tenantId() == tenant && d.projectId() == project
                && d.laneId() == lane && d.enabled())
                .orElseThrow(() -> CatalogErrors.invalid("车道绑定已变化或设备已停用，请刷新工作站"));
        if (!direction.equals(device.direction())) throw CatalogErrors.invalid("车道方向已变化，请刷新工作站");
        if (!device.online()) throw CatalogErrors.invalid("相机离线，请检查设备连接");
        if (!device.simulator() && !commands.manualGateReady(device))
            throw CatalogErrors.invalid("请确认主相机绑定，并在设备管理中验证当前车道的相机通信");
        var data = json.createObjectNode().put("source", "WORKBENCH").put("operatorId", operator)
                .put("plateNo", plate.strip().toUpperCase(java.util.Locale.ROOT)).put("vehicleType", expectedType)
                .put("remark", Objects.toString(remark, "").strip());
        var event = new DeviceEvent(device, "desk-" + java.util.UUID.randomUUID(), EventType.PLATE_RECOGNITION,
                Instant.now(), false, data);
        if (event.plateNo() == null || !PLATE.matcher(event.plateNo()).matches())
            throw CatalogErrors.invalid("请输入有效车牌号");
        var normalized = json.createObjectNode().put("eventId", event.eventId())
                .put("eventType", event.eventType().name()).put("occurredAt", event.occurredAt().toString());
        normalized.set("data", data);
        if (!devices.inbound(event, "workbench/manual-plate", 0, data.toString(), normalized.toString(), "PROCESSED"))
            throw CatalogErrors.invalid("手动识别记录未保存");
        devices.recognition(device, event.eventId(), event.plateNo(), "RECOGNIZED", false, event.occurredAt());
        process(event, operator, expectedType);
        notice(event, "PLATE_RECOGNIZED");
        return ledger.decision(event);
    }

    private void process(DeviceEvent event, Long operator) {
        process(event, operator, null);
    }

    private void process(DeviceEvent event, Long operator, String expectedType) {
        if (event.eventType() != EventType.PLATE_RECOGNITION && event.eventType() != EventType.PASSAGE_CONFIRMED
                && event.eventType() != EventType.HISTORY_RECORD) {
            return;
        }
        String plate = event.plateNo();
        boolean deskOnly = event.observationOnly() && event.eventType()==EventType.PLATE_RECOGNITION
                && !event.historical() && "QY".equals(event.device().brand()) && "EXIT".equals(event.device().direction())
                && event.data().path("exitPlatePrompt").asBoolean(false) && plate!=null && PLATE.matcher(plate).matches()
                && !event.occurredAt().isBefore(Instant.now().minusSeconds(25))
                && !event.occurredAt().isAfter(Instant.now().plusSeconds(3)) && commands.manualGateReady(event.device());
        if (event.observationOnly() && !deskOnly) {
            String decision = event.historical() ? "HISTORY_ONLY" : plate == null ? "NO_PLATE" : "RECOGNIZED_ONLY";
            long passage = ledger.passage(event, plate, null, null, decision);
            if (!images.attachCameraImages(event, passage)) ledger.imageError(event, passage);
            if ("NO_PLATE".equals(decision) && event.eventType()==EventType.PLATE_RECOGNITION
                    && event.device().liveGate() && event.device().hasS100()
                    && event.data().path("scanEligible").asBoolean(false)
                    && !event.occurredAt().isBefore(Instant.now().minusSeconds(25))
                    && !event.occurredAt().isAfter(Instant.now().plusSeconds(3))) {
                String token=java.util.UUID.randomUUID().toString().replace("-","");
                if (ledger.offerScan(event,token))
                    events.publishEvent(new cn.iocoder.yudao.module.parking.device.service.CameraLedService.Prompt(
                            event.device(),event.occurredAt(),token,null,"NO_PLATE",null,passage));
            }
            if ("RECOGNIZED_ONLY".equals(decision) && event.eventType()==EventType.PLATE_RECOGNITION
                    && (("QY".equals(event.device().brand()) && event.data().path("exitPlatePrompt").asBoolean(false))
                        || ("HX".equals(event.device().brand()) && event.data().path("plateDisplayEligible").asBoolean(false)))
                    && PLATE.matcher(plate).matches()) {
                events.publishEvent(new cn.iocoder.yudao.module.parking.device.service.CameraLedService.Prompt(
                        event.device(),event.occurredAt(),plate,
                        ledger.vehicleType(event.device().tenantId(),event.device().projectId(),plate,event.occurredAt()),
                        decision,null));
            }
            return;
        }
        if (event.historical() || event.occurredAt().isBefore(Instant.now().minusSeconds(25))) {
            recordPassage(event, plate, null, null, "HISTORY_ONLY");
            return;
        }
        if (plate == null || !PLATE.matcher(plate).matches()) {
            reject(event, null, null, "INVALID_PLATE");
            return;
        }
        long tenant = event.device().tenantId();
        long project = event.device().projectId();
        Optional<Integer> capacity = ledger.lockProject(tenant, project);
        if (capacity.isEmpty()) {
            reject(event, plate, null, "PROJECT_DISABLED");
            return;
        }
        Visit visit = ledger.active(tenant, project, plate).orElse(null);
        boolean entrance = "ENTRY".equals(event.device().direction());
        if (event.eventType() == EventType.PASSAGE_CONFIRMED) {
            confirm(event, plate, visit, entrance);
            return;
        }
        String type = ledger.vehicleType(tenant, project, plate, event.occurredAt());
        if (entrance && "MONTHLY".equals(type) && ledger.restrictedArea(tenant,project,plate,event.occurredAt(),null,event.device().laneId())) {
            reject(event,plate,visit,type,"LANE_DENIED");
            return;
        }
        boolean overflow = visit != null ? visit.monthlyOverflow()
                : entrance && "MONTHLY".equals(type) && ledger.monthlyFull(tenant, project, plate, event.occurredAt());
        if (entrance && overflow && "MONTHLY".equals(type) && "DENY".equals(ledger.settings(tenant,project).overflowMode())) {
            reject(event,plate,visit,type,"PARK_FULL");
            return;
        }
        if (overflow && !"BLACKLIST".equals(type)) type = "TEMPORARY";
        if (expectedType != null && !"AUTO".equals(expectedType) && !"BLACKLIST".equals(type)
                && !expectedType.equals(type))
            throw CatalogErrors.invalid("车辆类型与当前车牌权益不符，请使用自动匹配");
        Mode mode = rules.resolve(tenant, project, event.device().laneId(), overflow ? null : plate, type);
        if (mode == Mode.DENY) {
            reject(event, plate, visit, type, "BLACKLIST".equals(type) ? "BLACKLIST" : "LANE_DENIED");
            return;
        }
        Settings settings = ledger.settings(tenant, project);
        boolean military = settings.militaryAuto() && !"BLACKLIST".equals(type) && SERVICE_PLATE.matcher(plate).matches();
        if (military) {
            if (!entrance && (visit == null || visit.entryAt() == null)
                    && rules.deniesMissing(tenant,project,event.device().laneId(),plate,type)) {
                reject(event,plate,visit,type,"NO_ENTRY");
                return;
            }
            type = "FREE";
            overflow = false;
        }
        if (entrance && operator != null && expectedType == null && mode != Mode.MANUAL) {
            throw CatalogErrors.invalid("开闸设置已变化，请重新识别");
        }
        Long area=ledger.innerArea(tenant,project,event.device().laneId()).orElse(null);
        if (area!=null) {
            inner(event,plate,type,visit,mode,operator,area,entrance,settings);
            return;
        }
        if (visit!=null && InnerBilling.open(ledger.stays(visit))!=null) {
            reject(event,plate,visit,type,"INNER_ACTIVE");
            return;
        }
        if (entrance) {
            enter(event, plate, type, visit, capacity.get(), mode, operator, overflow, settings);
        } else {
            leave(event, plate, type, visit, mode, operator, settings.zeroAuto(), military);
        }
    }

    // Repeated recognition must not overwrite a reserved discount or a live payment quote.
    private boolean keepQuote(DeviceEvent event,Visit visit,Order order,String type) {
        if (order==null || !"UNPAID".equals(order.status())) return false;
        long t=order.tenantId(),p=order.projectId();
        if (!ledger.reserved(t,p,order.id()) && !ledger.paymentPending(t,p,order.id())) return false;
        ledger.pendingExit(visit,event,type,null);
        recordPassage(event,visit.plateNo(),visit.id(),type,"PAYMENT_REQUIRED");
        notice(event,"ORDER_CREATED");
        return true;
    }

    private void inner(DeviceEvent event,String plate,String type,Visit visit,Mode mode,Long operator,
                       long area,boolean entrance,Settings settings) {
        if (visit==null || visit.entryAt()==null || "PENDING_ENTRY".equals(visit.status())) {
            reject(event,plate,visit,type,"NO_ENTRY");
            return;
        }
        long tenant=visit.tenantId(),project=visit.projectId();
        var at=event.occurredAt();
        var stays=ledger.stays(visit);
        var current=InnerBilling.open(stays);
        var order=ledger.orderByVisit(visit).orElse(null);
        if (entrance) {
            if (!"IN_PARK".equals(visit.status()) || current!=null || (order!=null && order.dueCents()>0)) {
                reject(event,plate,visit,type,"DUPLICATE_ENTRY");
                return;
            }
            var last=stays.isEmpty()?visit.entryAt():stays.getLast().exitAt();
            if (at.isBefore(last.toInstant(ZoneOffset.UTC))) {
                reject(event,plate,visit,type,"INVALID_TIME");
                return;
            }
            var plan=ledger.innerPlan(tenant,project);
            Long version=plan.ruleId()==null?null:ledger.effectiveRule(tenant,project,plan.ruleId(),at)
                    .map(FeeRule::version).orElse(null);
            if (plan.ruleId()!=null && version==null) {
                reject(event,plate,visit,type,"NO_FEE_RULE");
                return;
            }
            if (requiresConfirmation(event,operator,mode)) {
                recordPassage(event,plate,visit.id(),type,"MANUAL_REQUIRED");
                notice(event,"MANUAL_REQUIRED");
                return;
            }
            String command=requestLaneGate(event,plate,"ENTRY_"+type,operator);
            if (command==null) {
                reject(event,plate,visit,type,"GATE_UNAVAILABLE");
                return;
            }
            long passage=recordPassage(event,plate,visit.id(),type,"PENDING_ENTRY",deskRelease(event,operator));
            ledger.startInner(visit,area,version,plan.collectHere(),command,passage,
                    order==null?0:Math.addExact(order.paidCents(),order.discountCents()));
            return;
        }
        if (current==null || current.entryAt()==null || current.areaId()!=area) {
            reject(event,plate,visit,type,"NO_ENTRY");
            return;
        }
        Instant entry=current.entryAt().toInstant(ZoneOffset.UTC);
        if (at.isBefore(entry)) {
            reject(event,plate,visit,type,"INVALID_TIME");
            return;
        }
        if (keepQuote(event,visit,order,type)) return;
        if (current.collectHere() && current.ruleVersionId()!=null && !"FREE".equals(type) && !"MONTHLY".equals(type)) {
            var rule=ledger.rule(tenant,project,current.ruleVersionId()).orElseThrow(CatalogErrors::notFound);
            long previous=current.priorCredit();
            boolean grace=order!=null && "PAID".equals(order.status()) && order.paidAt()!=null
                    && !order.paidAt().isBefore(current.entryAt()) && order.paidCents()+order.discountCents()>previous
                    && billing.insideGrace(order.paidAt().toInstant(ZoneOffset.UTC),at,rule.graceSeconds());
            if (!grace) {
                Instant start=visit.monthlyOverflow()?entry:chargeStart(tenant,project,plate,entry,at);
                Instant end=visit.monthlyOverflow()?ledger.promotedAt(visit).filter(t->t.isBefore(at))
                        .map(t->t.isBefore(entry)?entry:t).orElse(at):at;
                long amount=billing.quote(rule,start,end,0,0,false).originalCents();
                var quote=InnerBilling.balance(Math.addExact(previous,amount),order);
                if (quote.dueCents()>0) {
                    ledger.due(visit,rule,quote.originalCents(),quote.discountCents(),quote.dueCents(),at);
                    ledger.pendingExit(visit,event,type,null);
                    recordPassage(event,plate,visit.id(),type,"PAYMENT_REQUIRED");
                    notice(event,"ORDER_CREATED");
                    return;
                }
                if (!settings.zeroAuto() && amount==0) mode=Mode.MANUAL;
            }
        } else if (order!=null && order.dueCents()>0) {
            reject(event,plate,visit,type,"INNER_ACTIVE");
            return;
        }
        if (requiresConfirmation(event,operator,mode)) {
            recordPassage(event,plate,visit.id(),type,"MANUAL_REQUIRED");
            notice(event,"MANUAL_REQUIRED");
        } else if (event.observationOnly()) {
            recordPassage(event,plate,visit.id(),type,"NO_CHARGE");
        } else {
            releaseExit(event,plate,type,visit,"EXIT_"+type,operator);
        }
    }

    private void enter(DeviceEvent event, String plate, String type, Visit active, int capacity, Mode mode, Long operator, boolean overflow, Settings settings) {
        if ("BLACKLIST".equals(type)) {
            reject(event, plate, active, type, "BLACKLIST");
            return;
        }
        boolean desk = deskRelease(event, operator);
        long tenant = event.device().tenantId();
        long project = event.device().projectId();
        if (active != null && "TEMPORARY".equals(type) && !settings.temporaryReentry()) {
            reject(event,plate,active,type,"DUPLICATE_ENTRY");
            return;
        }
        if (active == null && !settings.fullAuto() && ledger.reservedSpaces(tenant, project) >= capacity) {
            reject(event, plate, null, type, "PARK_FULL");
            return;
        }
        var rule = overflow ? ledger.overflowRule(tenant, project, event.occurredAt())
                : ledger.vehicleRule(tenant, project, plate, type, event.occurredAt());
        Long ruleVersion = rule.map(FeeRule::version).orElse(null);
        if (ruleVersion == null && "TEMPORARY".equals(type)) {
            reject(event, plate, null, type, "NO_FEE_RULE");
            return;
        }
        if (mode == Mode.MANUAL && (operator == null || desk)) {
            recordPassage(event, plate, null, type, "MANUAL_REQUIRED");
            notice(event, "MANUAL_REQUIRED");
            return;
        }
        String commandId = requestLaneGate(event, plate, "ENTRY_" + type, operator);
        if (commandId == null) {
            reject(event, plate, null, type, "GATE_UNAVAILABLE");
            return;
        }
        if (active != null && !ledger.supersedeEntry(active))
            throw CatalogErrors.invalid("车辆状态已变化，请重新识别");
        long visitId = ledger.begin(event, plate, type, ruleVersion, commandId, overflow);
        if (overflow && "SMART".equals(settings.overflowMode()))
            ledger.queueSmart(tenant,project,plate,event.occurredAt(),visitId);
        recordPassage(event, plate, visitId, type, "PENDING_ENTRY", desk);
    }

    private void leave(DeviceEvent event, String plate, String type, Visit visit, Mode mode, Long operator, boolean zeroAuto, boolean military) {
        if (visit == null || visit.entryAt() == null) {
            missingEntry(event, plate, type, visit, mode, operator, zeroAuto, military);
            return;
        }
        if ("PENDING_ENTRY".equals(visit.status())) {
            reject(event, plate, visit, type, "NO_ENTRY");
            return;
        }
        if (event.occurredAt().isBefore(visit.entryAt().toInstant(ZoneOffset.UTC))) {
            reject(event, plate, visit, type, "INVALID_TIME");
            return;
        }
        var stays=ledger.stays(visit);
        Order order = ledger.orderByVisit(visit).orElse(null);
        if (keepQuote(event,visit,order,type)) return;
        FeeRule rule = ruleFor(event, visit, type).orElse(null);
        if (order != null && order.dueCents()>0 && ("FREE".equals(type) || "MONTHLY".equals(type))) {
            ledger.pendingExit(visit,event,type,null);
            recordPassage(event,plate,visit.id(),type,"PAYMENT_REQUIRED");
            notice(event,"ORDER_CREATED");
            return;
        }
        String reason = "EXIT_" + type;
        if (!("FREE".equals(type) || "MONTHLY".equals(type))) {
            if (rule == null) {
                reject(event, plate, visit, type, "NO_FEE_RULE");
                return;
            }
            if (order != null && "PAID".equals(order.status()) && order.paidAt() != null
                    && InnerBilling.outerGrace(stays,order)
                    && billing.insideGrace(order.paidAt().toInstant(ZoneOffset.UTC), event.occurredAt(), rule.graceSeconds())) {
                reason = "PAYMENT_GRACE";
            } else {
                Instant entry = visit.entryAt().toInstant(ZoneOffset.UTC);
                Instant billFrom = visit.monthlyOverflow() ? entry : chargeStart(visit.tenantId(), visit.projectId(), plate, entry, event.occurredAt());
                Instant cutoff = visit.monthlyOverflow() ? ledger.promotedAt(visit)
                        .filter(t -> t.isBefore(event.occurredAt())).map(t -> t.isBefore(entry) ? entry : t)
                        .orElse(event.occurredAt()) : event.occurredAt();
                var quote = InnerBilling.outer(billing,ledger,visit,rule,billFrom,cutoff,order,stays);
                if (quote.dueCents() > 0) {
                    ledger.due(visit, rule, quote.originalCents(), quote.discountCents(), quote.dueCents(), event.occurredAt());
                    ledger.pendingExit(visit, event, type, null);
                    recordPassage(event, plate, visit.id(), type, "PAYMENT_REQUIRED");
                    notice(event, "ORDER_CREATED");
                    return;
                }
                if (!zeroAuto && (order == null || order.paidCents() == 0)) mode = Mode.MANUAL;
                reason = "NO_BALANCE_DUE";
            }
        }
        if (requiresConfirmation(event, operator, mode)) {
            recordPassage(event, plate, visit.id(), type, "MANUAL_REQUIRED");
            notice(event, "MANUAL_REQUIRED");
            return;
        }
        if (event.observationOnly()) {
            recordPassage(event,plate,visit.id(),type,"NO_CHARGE");
            return;
        }
        releaseExit(event, plate, type, visit, reason, operator);
    }

    private void missingEntry(DeviceEvent event, String plate, String type, Visit visit, Mode mode, Long operator, boolean zeroAuto, boolean military) {
        var device = event.device();
        long tenant = device.tenantId();
        long project = device.projectId();
        var policy = military ? new LaneGateRules.Policy(LaneGateRules.Missing.AUTO,null,null)
                : rules.missing(tenant, project, device.laneId(), plate, type);
        Instant now = event.occurredAt();
        if (policy.noEntryMode() == LaneGateRules.Missing.DENY) {
            reject(event, plate, visit, type, "NO_ENTRY");
            return;
        }
        Order order = visit == null ? null : ledger.orderByVisit(visit).orElse(null);
        if (keepQuote(event,visit,order,type)) return;
        Instant start = null;
        Long version = null;
        long original = 0;
        if (policy.noEntryMode() == LaneGateRules.Missing.RECENT) {
            start = ledger.recentExit(tenant, project, plate, now, policy.recentMinutes()).orElse(null);
            if (start == null) {
                reject(event, plate, visit, type, "NO_RECENT_EXIT");
                return;
            }
            FeeRule rule = visit == null ? ledger.vehicleRule(tenant, project, plate, type, now).orElse(null)
                    : ruleFor(event, visit, type).orElse(null);
            if (rule == null) {
                reject(event, plate, visit, type, "NO_FEE_RULE");
                return;
            }
            version = rule.version();
            if ("TEMPORARY".equals(type)) start = chargeStart(tenant, project, plate, start, now);
            original = billing.quote(rule, start, now, 0, 0, false).originalCents();
            if (order != null && order.paidAt() != null && billing.insideGrace(
                    order.paidAt().toInstant(ZoneOffset.UTC), now, rule.graceSeconds())) {
                original = order.paidCents();
            }
        } else if (policy.noEntryMode() == LaneGateRules.Missing.MINIMUM) {
            original = policy.minimumCents();
        }
        // An unpaid order remains payable even if the vehicle changes lanes.
        long paid = order == null ? 0 : order.paidCents();
        if (order != null && order.dueCents() > 0 && original < paid + order.dueCents()) {
            original = paid + order.dueCents();
            version = order.ruleVersionId();
        }
        if (original > paid) {
            if (visit == null) visit = ledger.exitOnly(event, plate, type, version, start);
            ledger.charge(visit, version, original, 0, original - paid, now);
            ledger.pendingExit(visit, event, type, null);
            recordPassage(event, plate, visit.id(), type, "PAYMENT_REQUIRED");
            notice(event, "ORDER_CREATED");
            return;
        }
        if (!zeroAuto && "TEMPORARY".equals(type) && paid == 0 && policy.noEntryMode()==LaneGateRules.Missing.RECENT)
            mode = Mode.MANUAL;
        if (requiresConfirmation(event, operator, mode)) {
            recordPassage(event, plate, visit == null ? null : visit.id(), type, "MANUAL_REQUIRED");
            notice(event, "MANUAL_REQUIRED");
            return;
        }
        if (event.observationOnly()) {
            recordPassage(event,plate,visit==null?null:visit.id(),type,"NO_CHARGE");
            return;
        }
        if (visit == null) visit = ledger.exitOnly(event, plate, type, version, start);
        releaseExit(event, plate, type, visit, "NO_ENTRY_" + policy.noEntryMode(), operator);
    }

    public String releaseChargedVehicle(cn.iocoder.yudao.module.parkingdevice.core.model.DeviceContext device,
                                        Visit visit, String type, long operator, String method) {
        var event = new DeviceEvent(device,"desk-"+java.util.UUID.randomUUID(),EventType.PLATE_RECOGNITION,
                Instant.now(),false,json.createObjectNode().put("plateNo",visit.plateNo())
                        .put("operatorId",operator).put("source","WORKBENCH"));
        String command = requestLaneGate(event,visit.plateNo(),"EXIT_"+method,operator);
        if (command==null) throw CatalogErrors.invalid("未生成开闸指令，订单未结算，请检查相机通信和在途指令");
        ledger.pendingExit(visit,event,type,command);
        recordPassage(event,visit.plateNo(),visit.id(),type,"PENDING_EXIT",true);
        return command;
    }

    private void releaseExit(DeviceEvent event, String plate, String type, Visit visit, String reason, Long operator) {
        String command = requestLaneGate(event, plate, reason, operator);
        if (command == null) {
            reject(event, plate, visit, type, "GATE_UNAVAILABLE");
            return;
        }
        ledger.pendingExit(visit, event, type, command);
        recordPassage(event, plate, visit.id(), type, "PENDING_EXIT", deskRelease(event, operator));
    }

    // Re-evaluate the fee before accepting a zero-fee manual approval on an automatic lane.
    private boolean requiresConfirmation(DeviceEvent event, Long operator, Mode mode) {
        if (operator != null && event.eventId().startsWith("manual-") && mode != Mode.MANUAL)
            throw CatalogErrors.invalid("开闸设置已变化，请重新识别");
        return mode == Mode.MANUAL && (operator == null || deskRelease(event,operator));
    }

    private boolean deskRelease(DeviceEvent event, Long operator) {
        return operator != null && event.eventId().startsWith("desk-")
                && "WORKBENCH".equals(event.data().path("source").asText());
    }

    private Instant chargeStart(long tenant, long project, String plate, Instant entry, Instant cutoff) {
        return ledger.lastExpiry(tenant, project, plate, cutoff).filter(end -> end.isAfter(entry)).orElse(entry);
    }

    private Optional<FeeRule> ruleFor(DeviceEvent event, Visit visit, String type) {
        return visit.ruleVersionId() == null
                ? ledger.vehicleRule(visit.tenantId(), visit.projectId(), visit.plateNo(), type, event.occurredAt())
                : ledger.rule(visit.tenantId(), visit.projectId(), visit.ruleVersionId());
    }

    private void confirm(DeviceEvent event, String plate, Visit visit, boolean entrance) {
        // VZ reports vehicle passage separately, without echoing the relay command ID.
        String commandId = "VZ".equals(event.device().brand()) && visit != null && event.device().liveGate()
                && event.data().path("triggerType").asInt() == 67
                ? Objects.toString(visit.commandId(),"") : event.data().path("commandId").asText("");
        Long area=ledger.innerArea(event.device().tenantId(),event.device().projectId(),event.device().laneId()).orElse(null);
        if (area!=null) {
            if (visit!=null && !commandId.isEmpty() && commandId.equals(visit.commandId())
                    && ledger.commandExecuted(event,commandId) && ledger.confirmInner(event,area,commandId,false))
                notice(event,entrance?"VEHICLE_ENTERED":"VEHICLE_EXITED");
            return;
        }
        String expected = entrance ? "PENDING_ENTRY" : "PENDING_EXIT";
        Long expectedLane = visit == null ? null : entrance ? visit.entryLaneId() : visit.exitLaneId();
        if (visit == null || !expected.equals(visit.status()) || commandId.isEmpty()
                || !Objects.equals(visit.commandId(), commandId)
                || !Objects.equals(expectedLane, event.device().laneId())
                || !ledger.commandExecuted(event, commandId)) {
            reject(event, plate, visit, "UNEXPECTED_PASSAGE");
            return;
        }
        ledger.confirm(visit, entrance, event.occurredAt());
        if (!entrance) ledger.promoteWaiting(visit.tenantId(),visit.projectId(),event.occurredAt());
        recordPassage(event, plate, visit.id(), visit.vehicleType(), entrance ? "VEHICLE_ENTERED" : "VEHICLE_EXITED");
        notice(event, entrance ? "VEHICLE_ENTERED" : "VEHICLE_EXITED");
    }

    private void notice(DeviceEvent event, String type) {
        var device = event.device();
        events.publishEvent(new ParkingSignal(type, device.tenantId(), device.projectId(), device.laneId(), false));
    }

    public String afterPayment(Visit visit) {
        return afterPayment(visit,null);
    }

    // Online settlement only releases the exact, still-current recent recognition.
    public String afterPayment(Visit visit,Instant observedAt) {
        if (visit.exitDeviceId() == null || visit.exitLaneId() == null) return null;
        String type = ledger.vehicleType(visit.tenantId(), visit.projectId(), visit.plateNo(), Instant.now());
        if (visit.monthlyOverflow() && !"BLACKLIST".equals(type)) type = "TEMPORARY";
        Mode mode = rules.resolve(visit.tenantId(), visit.projectId(), visit.exitLaneId(),
                visit.monthlyOverflow() ? null : visit.plateNo(), type);
        if (visit.entryAt() == null && mode != Mode.DENY) {
            var policy = rules.missing(visit.tenantId(), visit.projectId(), visit.exitLaneId(), visit.plateNo(), type);
            if (policy.noEntryMode() == LaneGateRules.Missing.DENY) mode = Mode.DENY;
        }
        if (mode != Mode.AUTO) {
            rules.paymentDecision(visit.tenantId(), visit.projectId(), visit.exitDeviceId(), visit.lastEventId(), mode);
            return null;
        }
        if (observedAt!=null) {
            var camera=devices.byId(visit.exitDeviceId()).filter(d->d.liveGate() && d.online()
                    && d.tenantId()==visit.tenantId() && d.projectId()==visit.projectId()
                    && d.laneId()==visit.exitLaneId() && "EXIT".equals(d.direction())).orElse(null);
            if (camera==null || observedAt.isBefore(Instant.now().minusSeconds(25))) return null;
            var event=new DeviceEvent(camera,visit.lastEventId(),EventType.PLATE_RECOGNITION,observedAt,false,
                    json.createObjectNode().put("plateNo",visit.plateNo()));
            return requestLaneGate(event,visit.plateNo(),"EXIT_WECHAT",null);
        }
        return requestGate(visit.exitDeviceId(), visit.lastEventId(), visit.plateNo(), "MOCK_PAYMENT", null);
    }

    private String requestLaneGate(DeviceEvent event, String plate, String reason, Long operator) {
        if (!event.device().liveGate() && (operator == null || !event.device().supportedCamera())) {
            return requestGate(event.device().id(), event.eventId(), plate, reason, operator);
        }
        return commands.enqueueLaneOpen(event, operator == null ? reason : "MANUAL_" + reason, operator);
    }

    private String requestGate(long deviceId, String eventId, String plate, String reason, Long operator) {
        var device = devices.byId(deviceId);
        if (device.isEmpty() || !device.get().simulator() || !device.get().online()) {
            return null;
        }
        try {
            return commands.enqueue(device.get(), CommandType.OPEN_GATE, eventId, operator, operator == null ? reason : "MANUAL_" + reason, plate,
                    json.createObjectNode().put("plateNo", plate).put("reason", reason));
        } catch (ProtocolException exception) {
            return null;
        }
    }

    private void recordPassage(DeviceEvent event, String plate, Long session, String type, String decision) {
        recordPassage(event, plate, session, type, decision, false);
    }

    private long recordPassage(DeviceEvent event, String plate, Long session, String type, String decision, boolean desk) {
        long id = ledger.passage(event, plate, session, type, decision);
        if (event.observationOnly()) {
            if (!images.attachCameraImages(event,id)) ledger.imageError(event,id);
            if (!event.historical() && ("NO_CHARGE".equals(decision) || "PAYMENT_REQUIRED".equals(decision))) {
                events.publishEvent(new cn.iocoder.yudao.module.parking.device.service.CameraLedService.Prompt(
                        event.device(),event.occurredAt(),plate,type,decision,session,id));
            }
            return id;
        }
        if (event.device().liveGate()) images.attachCameraImages(event, id);
        if (!event.device().liveGate() && !event.historical() && event.eventId().startsWith("desk-")
                && ("PAYMENT_REQUIRED".equals(decision)
                    || ("MANUAL_REQUIRED".equals(decision) && "ENTRY".equals(event.device().direction())))) {
            events.publishEvent(new cn.iocoder.yudao.module.parking.device.service.CameraLedService.Prompt(
                    event.device(),event.occurredAt(),plate,type,decision,session,id));
        }
        if ((desk || event.device().liveGate()) && !event.historical() && !event.observationOnly()
                && event.eventType()==EventType.PLATE_RECOGNITION && plate != null && !"HISTORY_ONLY".equals(decision)) {
            events.publishEvent(new cn.iocoder.yudao.module.parking.device.service.CameraLedService.Prompt(
                    event.device(), event.occurredAt(), plate, type, desk ? "DESK_" + event.device().direction() : decision, session, id));
        }
        return id;
    }

    private void reject(DeviceEvent event, String plate, Visit visit, String reason) {
        reject(event, plate, visit, visit == null ? null : visit.vehicleType(), reason);
    }

    private void reject(DeviceEvent event, String plate, Visit visit, String type, String reason) {
        Long sessionId = visit == null ? null : visit.id();
        ledger.exception(event, plate, sessionId, reason);
        recordPassage(event, plate, sessionId, type, reason);
    }

    @Scheduled(fixedDelay = 5000)
    public void expirePending() {
        ledger.expirePending();
    }
}
