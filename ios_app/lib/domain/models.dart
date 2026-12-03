// 领域模型：与 Android 版 com.lpr.fieldconfig.domain.Models.kt 一一对应。
library;

enum DeviceStatus { unknown, checking, online, offline, error }

enum DeviceCapability {
  networkRead,
  networkWrite,
  firmwareRead,
  restart,
  encodeRead,
  encodeWrite,
  osdRead,
  osdWrite,
  manualResultRead,
  manualResultWrite,
  manualTrigger,
  ledControl,
  whitelistRead,
  whitelistWrite,
  webFallback,
}

enum CapabilityState { unknown, supported, unsupported }

enum WhitelistSyncState { local, pending, synced, failed }

enum BitrateMode { cbr, vbr }

enum RuleDirection { any, forward, backward, both }

enum ConfigKind { network, encode, osd, rule, manualResult, other }

class CapabilitySet {
  final Map<DeviceCapability, CapabilityState> states;

  const CapabilitySet([this.states = const {}]);

  CapabilityState get(DeviceCapability capability) =>
      states[capability] ?? CapabilityState.unknown;

  CapabilitySet withState(DeviceCapability capability, CapabilityState state) {
    final next = Map<DeviceCapability, CapabilityState>.from(states);
    next[capability] = state;
    return CapabilitySet(next);
  }

  bool get fullyVerified => states.values.every(
    (state) => state != CapabilityState.unknown,
  );

  static CapabilitySet fromNames(Iterable<String> names) {
    final map = <DeviceCapability, CapabilityState>{};
    for (final name in names) {
      final cap = DeviceCapability.values.where((c) => c.name == name);
      if (cap.isNotEmpty) map[cap.first] = CapabilityState.supported;
    }
    return CapabilitySet(map);
  }

  List<String> toNames() => states.entries
      .where((entry) => entry.value == CapabilityState.supported)
      .map((entry) => entry.key.name)
      .toList();
}

class NetworkConfig {
  final String ip;
  final String netmask;
  final String gateway;
  final String dns;
  final int httpPort;
  final String? deviceName;

  const NetworkConfig({
    required this.ip,
    required this.netmask,
    required this.gateway,
    required this.dns,
    required this.httpPort,
    this.deviceName,
  });

  NetworkConfig copyWith({
    String? ip,
    String? netmask,
    String? gateway,
    String? dns,
    int? httpPort,
    String? deviceName,
    bool clearDeviceName = false,
  }) {
    return NetworkConfig(
      ip: ip ?? this.ip,
      netmask: netmask ?? this.netmask,
      gateway: gateway ?? this.gateway,
      dns: dns ?? this.dns,
      httpPort: httpPort ?? this.httpPort,
      deviceName: clearDeviceName ? null : (deviceName ?? this.deviceName),
    );
  }

  Map<String, dynamic> toJson() => {
    'ip': ip,
    'netmask': netmask,
    'gateway': gateway,
    'dns': dns,
    'httpPort': httpPort,
    if (deviceName != null) 'deviceName': deviceName,
  };

  factory NetworkConfig.fromJson(Map<String, dynamic> json) => NetworkConfig(
    ip: json['ip'] as String? ?? '',
    netmask: json['netmask'] as String? ?? '255.255.255.0',
    gateway: json['gateway'] as String? ?? '',
    dns: json['dns'] as String? ?? '',
    httpPort: (json['httpPort'] as num?)?.toInt() ?? 80,
    deviceName: json['deviceName'] as String?,
  );
}

class FirmwareVersion {
  final int major;
  final int minor;
  final int patch;
  final int build;

  const FirmwareVersion({
    required this.major,
    required this.minor,
    required this.patch,
    required this.build,
  });

  String get text => '$major.$minor.$patch.$build';

  factory FirmwareVersion.parse(String value) {
    final parts = value.trim().split('.');
    int at(int index) =>
        index < parts.length ? int.tryParse(parts[index].trim()) ?? 0 : 0;
    return FirmwareVersion(
      major: at(0),
      minor: at(1),
      patch: at(2),
      build: at(3),
    );
  }

  @override
  String toString() => text;
}

class EncodeParams {
  final int channel;
  final int streamIndex;
  final int width;
  final int height;
  final int frameRate;
  final int bitrate;
  final BitrateMode bitrateMode;
  final String encodeType;
  final int imageQuality;
  final String rawJson;
  final String resolution;
  final String rateType;
  final String dataRate;
  final String videoQuality;
  final int encodeTypeCode;

  const EncodeParams({
    this.channel = 0,
    this.streamIndex = 0,
    this.width = 1920,
    this.height = 1080,
    this.frameRate = 25,
    this.bitrate = 2048,
    this.bitrateMode = BitrateMode.cbr,
    this.encodeType = 'H264',
    this.imageQuality = 0,
    this.rawJson = '',
    this.resolution = '',
    this.rateType = '',
    this.dataRate = '',
    this.videoQuality = '',
    this.encodeTypeCode = 0,
  });

  Map<String, dynamic> toJson() => {
    'channel': channel,
    'streamIndex': streamIndex,
    'width': width,
    'height': height,
    'frameRate': frameRate,
    'bitrate': bitrate,
    'bitrateMode': bitrateMode.name,
    'encodeType': encodeType,
    'imageQuality': imageQuality,
    'rawJson': rawJson,
    'resolution': resolution,
    'rateType': rateType,
    'dataRate': dataRate,
    'videoQuality': videoQuality,
    'encodeTypeCode': encodeTypeCode,
  };

  factory EncodeParams.fromJson(Map<String, dynamic> json) => EncodeParams(
    channel: (json['channel'] as num?)?.toInt() ?? 0,
    streamIndex: (json['streamIndex'] as num?)?.toInt() ?? 0,
    width: (json['width'] as num?)?.toInt() ?? 1920,
    height: (json['height'] as num?)?.toInt() ?? 1080,
    frameRate: (json['frameRate'] as num?)?.toInt() ?? 25,
    bitrate: (json['bitrate'] as num?)?.toInt() ?? 2048,
    bitrateMode: json['bitrateMode'] == 'vbr'
        ? BitrateMode.vbr
        : BitrateMode.cbr,
    encodeType: json['encodeType'] as String? ?? 'H264',
    imageQuality: (json['imageQuality'] as num?)?.toInt() ?? 0,
    rawJson: json['rawJson'] as String? ?? '',
    resolution: json['resolution'] as String? ?? '',
    rateType: json['rateType'] as String? ?? '',
    dataRate: json['dataRate'] as String? ?? '',
    videoQuality: json['videoQuality'] as String? ?? '',
    encodeTypeCode: (json['encodeTypeCode'] as num?)?.toInt() ?? 0,
  );
}

class OsdParams {
  final bool timestampEnabled;
  final bool logoEnabled;
  final bool textEnabled;
  final int logoX;
  final int logoY;
  final int textX;
  final int textY;
  final String overlayText;
  final String dateFormat;
  final String rawJson;
  final bool realtimeShow;
  final bool distance;
  final String platePos;
  final bool realtimeResult;
  final String virtualLoopArea;
  final int textTimeout;

  const OsdParams({
    this.timestampEnabled = true,
    this.logoEnabled = false,
    this.textEnabled = false,
    this.logoX = 0,
    this.logoY = 0,
    this.textX = 0,
    this.textY = 0,
    this.overlayText = '',
    this.dateFormat = 'yyyy-MM-dd HH:mm:ss',
    this.rawJson = '',
    this.realtimeShow = false,
    this.distance = false,
    this.platePos = '',
    this.realtimeResult = false,
    this.virtualLoopArea = '',
    this.textTimeout = 0,
  });

  Map<String, dynamic> toJson() => {
    'timestampEnabled': timestampEnabled,
    'logoEnabled': logoEnabled,
    'textEnabled': textEnabled,
    'logoX': logoX,
    'logoY': logoY,
    'textX': textX,
    'textY': textY,
    'overlayText': overlayText,
    'dateFormat': dateFormat,
    'rawJson': rawJson,
    'realtimeShow': realtimeShow,
    'distance': distance,
    'platePos': platePos,
    'realtimeResult': realtimeResult,
    'virtualLoopArea': virtualLoopArea,
    'textTimeout': textTimeout,
  };

  factory OsdParams.fromJson(Map<String, dynamic> json) => OsdParams(
    timestampEnabled: json['timestampEnabled'] as bool? ?? true,
    logoEnabled: json['logoEnabled'] as bool? ?? false,
    textEnabled: json['textEnabled'] as bool? ?? false,
    logoX: (json['logoX'] as num?)?.toInt() ?? 0,
    logoY: (json['logoY'] as num?)?.toInt() ?? 0,
    textX: (json['textX'] as num?)?.toInt() ?? 0,
    textY: (json['textY'] as num?)?.toInt() ?? 0,
    overlayText: json['overlayText'] as String? ?? '',
    dateFormat: json['dateFormat'] as String? ?? 'yyyy-MM-dd HH:mm:ss',
    rawJson: json['rawJson'] as String? ?? '',
    realtimeShow: json['realtimeShow'] as bool? ?? false,
    distance: json['distance'] as bool? ?? false,
    platePos: json['platePos'] as String? ?? '',
    realtimeResult: json['realtimeResult'] as bool? ?? false,
    virtualLoopArea: json['virtualLoopArea'] as String? ?? '',
    textTimeout: (json['textTimeout'] as num?)?.toInt() ?? 0,
  );
}

class ManualPlateResult {
  final String plate;
  final String? plateColor;
  final String? plateType;
  final String? direction;
  final String? src;
  final String? dst;
  final String? time;

  const ManualPlateResult({
    required this.plate,
    this.plateColor,
    this.plateType,
    this.direction,
    this.src,
    this.dst,
    this.time,
  });

  Map<String, dynamic> toJson() => {
    'plate': plate,
    if (plateColor != null) 'plateColor': plateColor,
    if (plateType != null) 'plateType': plateType,
    if (direction != null) 'direction': direction,
    if (src != null) 'src': src,
    if (dst != null) 'dst': dst,
    if (time != null) 'time': time,
  };
}

class ManualResultParams {
  final bool? enabled;
  final String? mode;
  final List<ManualPlateResult> results;
  final String? rawJson;

  const ManualResultParams({
    this.enabled,
    this.mode,
    this.results = const [],
    this.rawJson,
  });
}

class ProbeResult {
  final bool reachable;
  final FirmwareVersion? firmware;
  final int? httpStatus;

  const ProbeResult({required this.reachable, this.firmware, this.httpStatus});
}

class CameraWhitelistRecord {
  final String plate;
  final bool enable;
  final String enableTime;
  final String overdueTime;
  final String segTimeStart;
  final String segTimeEnd;
  final String context;
  final bool needAlarm;
  final String vehicleCode;

  const CameraWhitelistRecord({
    required this.plate,
    this.enable = true,
    this.enableTime = '',
    this.overdueTime = '',
    this.segTimeStart = '00:00:00',
    this.segTimeEnd = '23:59:59',
    this.context = '',
    this.needAlarm = false,
    this.vehicleCode = '',
  });

  Map<String, dynamic> toWireJson() => {
    'enable_time': enableTime,
    'overdue_time': overdueTime,
    'enable': enable ? 1 : 0,
    'seg_time_start': segTimeStart,
    'seg_time_end': segTimeEnd,
    'context': context,
    'plate': plate,
    'need_alarm': needAlarm ? 1 : 0,
  };

  factory CameraWhitelistRecord.fromWireJson(Map<String, dynamic> json) {
    int flag(String key) {
      final value = json[key];
      if (value is num) return value.toInt();
      if (value is bool) return value ? 1 : 0;
      return int.tryParse(value?.toString() ?? '') ?? 0;
    }

    return CameraWhitelistRecord(
      plate: json['plate']?.toString() ?? '',
      enable: flag('enable') == 1,
      enableTime: json['enable_time']?.toString() ?? '',
      overdueTime: json['overdue_time']?.toString() ?? '',
      segTimeStart: json['seg_time_start']?.toString() ?? '00:00:00',
      segTimeEnd: json['seg_time_end']?.toString() ?? '23:59:59',
      context: json['context']?.toString() ?? '',
      needAlarm: flag('need_alarm') == 1,
      vehicleCode: json['vehicle_code']?.toString() ?? '',
    );
  }
}

class Device {
  final String id;
  final String name;
  final String parkingLot;
  final String serialNumber;
  final String host;
  final int httpPort;
  final int busPort;
  final String username;
  final String passwordCiphertext;
  final DeviceStatus status;
  final CapabilitySet capabilities;
  final DateTime? lastSeenAt;
  final String? firmwareVersion;
  final DateTime createdAt;
  final DateTime updatedAt;

  const Device({
    required this.id,
    required this.name,
    this.parkingLot = '',
    this.serialNumber = '',
    required this.host,
    this.httpPort = 80,
    this.busPort = 8131,
    this.username = 'admin',
    this.passwordCiphertext = '',
    this.status = DeviceStatus.unknown,
    this.capabilities = const CapabilitySet(),
    this.lastSeenAt,
    this.firmwareVersion,
    required this.createdAt,
    required this.updatedAt,
  });

  Device copyWith({
    String? id,
    String? name,
    String? parkingLot,
    String? serialNumber,
    String? host,
    int? httpPort,
    int? busPort,
    String? username,
    String? passwordCiphertext,
    DeviceStatus? status,
    CapabilitySet? capabilities,
    DateTime? lastSeenAt,
    bool clearLastSeenAt = false,
    String? firmwareVersion,
    bool clearFirmwareVersion = false,
    DateTime? createdAt,
    DateTime? updatedAt,
  }) {
    return Device(
      id: id ?? this.id,
      name: name ?? this.name,
      parkingLot: parkingLot ?? this.parkingLot,
      serialNumber: serialNumber ?? this.serialNumber,
      host: host ?? this.host,
      httpPort: httpPort ?? this.httpPort,
      busPort: busPort ?? this.busPort,
      username: username ?? this.username,
      passwordCiphertext: passwordCiphertext ?? this.passwordCiphertext,
      status: status ?? this.status,
      capabilities: capabilities ?? this.capabilities,
      lastSeenAt: clearLastSeenAt ? null : (lastSeenAt ?? this.lastSeenAt),
      firmwareVersion: clearFirmwareVersion
          ? null
          : (firmwareVersion ?? this.firmwareVersion),
      createdAt: createdAt ?? this.createdAt,
      updatedAt: updatedAt ?? this.updatedAt,
    );
  }

  Map<String, dynamic> toMap() => {
    'id': id,
    'name': name,
    'parkingLot': parkingLot,
    'serialNumber': serialNumber,
    'host': host,
    'httpPort': httpPort,
    'busPort': busPort,
    'username': username,
    'passwordCiphertext': passwordCiphertext,
    'status': status.name,
    'capabilities': capabilities.toNames().join(','),
    'lastSeenAt': lastSeenAt?.toIso8601String(),
    'firmwareVersion': firmwareVersion,
    'createdAt': createdAt.toIso8601String(),
    'updatedAt': updatedAt.toIso8601String(),
  };

  factory Device.fromMap(Map<String, dynamic> map) => Device(
    id: map['id'] as String,
    name: map['name'] as String? ?? '',
    parkingLot: map['parkingLot'] as String? ?? '',
    serialNumber: map['serialNumber'] as String? ?? '',
    host: map['host'] as String? ?? '',
    httpPort: (map['httpPort'] as num?)?.toInt() ?? 80,
    busPort: (map['busPort'] as num?)?.toInt() ?? 8131,
    username: map['username'] as String? ?? 'admin',
    passwordCiphertext: map['passwordCiphertext'] as String? ?? '',
    status: DeviceStatus.values.where((s) => s.name == map['status']).isEmpty
        ? DeviceStatus.unknown
        : DeviceStatus.values.firstWhere((s) => s.name == map['status']),
    capabilities: CapabilitySet.fromNames(
      (map['capabilities'] as String? ?? '').split(',').where((s) => s.isNotEmpty),
    ),
    lastSeenAt: map['lastSeenAt'] == null
        ? null
        : DateTime.tryParse(map['lastSeenAt'] as String),
    firmwareVersion: map['firmwareVersion'] as String?,
    createdAt: DateTime.tryParse((map['createdAt'] as String?) ?? '') ??
        DateTime.fromMillisecondsSinceEpoch(0),
    updatedAt: DateTime.tryParse((map['updatedAt'] as String?) ?? '') ??
        DateTime.fromMillisecondsSinceEpoch(0),
  );
}

class WhitelistEntry {
  final String id;
  final String plate;
  final bool enabled;
  final DateTime? expiresAt;
  final bool useTimeRange;
  final String timeStart;
  final String timeEnd;
  final bool alarm;
  final String vehicleCode;
  final String remark;
  final String devicePayloadJson;
  final WhitelistSyncState syncState;
  final DateTime? lastSyncedAt;

  const WhitelistEntry({
    required this.id,
    required this.plate,
    this.enabled = true,
    this.expiresAt,
    this.useTimeRange = false,
    this.timeStart = '00:00:00',
    this.timeEnd = '23:59:59',
    this.alarm = false,
    this.vehicleCode = '',
    this.remark = '',
    this.devicePayloadJson = '',
    this.syncState = WhitelistSyncState.local,
    this.lastSyncedAt,
  });

  WhitelistEntry copyWith({
    String? id,
    String? plate,
    bool? enabled,
    DateTime? expiresAt,
    bool clearExpiresAt = false,
    bool? useTimeRange,
    String? timeStart,
    String? timeEnd,
    bool? alarm,
    String? vehicleCode,
    String? remark,
    String? devicePayloadJson,
    WhitelistSyncState? syncState,
    DateTime? lastSyncedAt,
  }) {
    return WhitelistEntry(
      id: id ?? this.id,
      plate: plate ?? this.plate,
      enabled: enabled ?? this.enabled,
      expiresAt: clearExpiresAt ? null : (expiresAt ?? this.expiresAt),
      useTimeRange: useTimeRange ?? this.useTimeRange,
      timeStart: timeStart ?? this.timeStart,
      timeEnd: timeEnd ?? this.timeEnd,
      alarm: alarm ?? this.alarm,
      vehicleCode: vehicleCode ?? this.vehicleCode,
      remark: remark ?? this.remark,
      devicePayloadJson: devicePayloadJson ?? this.devicePayloadJson,
      syncState: syncState ?? this.syncState,
      lastSyncedAt: lastSyncedAt ?? this.lastSyncedAt,
    );
  }

  Map<String, dynamic> toMap() => {
    'id': id,
    'plate': plate,
    'enabled': enabled ? 1 : 0,
    'expiresAt': expiresAt?.toIso8601String(),
    'useTimeRange': useTimeRange ? 1 : 0,
    'timeStart': timeStart,
    'timeEnd': timeEnd,
    'alarm': alarm ? 1 : 0,
    'vehicleCode': vehicleCode,
    'remark': remark,
    'devicePayloadJson': devicePayloadJson,
    'syncState': syncState.name,
    'lastSyncedAt': lastSyncedAt?.toIso8601String(),
  };

  factory WhitelistEntry.fromMap(Map<String, dynamic> map) => WhitelistEntry(
    id: map['id'] as String,
    plate: map['plate'] as String? ?? '',
    enabled: (map['enabled'] as num?)?.toInt() != 0,
    expiresAt: map['expiresAt'] == null
        ? null
        : DateTime.tryParse(map['expiresAt'] as String),
    useTimeRange: (map['useTimeRange'] as num?)?.toInt() == 1,
    timeStart: map['timeStart'] as String? ?? '00:00:00',
    timeEnd: map['timeEnd'] as String? ?? '23:59:59',
    alarm: (map['alarm'] as num?)?.toInt() == 1,
    vehicleCode: map['vehicleCode'] as String? ?? '',
    remark: map['remark'] as String? ?? '',
    devicePayloadJson: map['devicePayloadJson'] as String? ?? '',
    syncState: WhitelistSyncState.values
            .where((s) => s.name == map['syncState'])
            .isEmpty
        ? WhitelistSyncState.local
        : WhitelistSyncState.values
            .firstWhere((s) => s.name == map['syncState']),
    lastSyncedAt: map['lastSyncedAt'] == null
        ? null
        : DateTime.tryParse(map['lastSyncedAt'] as String),
  );

  CameraWhitelistRecord toCameraRecord() => CameraWhitelistRecord(
    plate: plate,
    enable: enabled,
    enableTime: DateTime.now().toString().substring(0, 19).replaceFirst('T', ' '),
    overdueTime: expiresAt?.toString().substring(0, 19).replaceFirst('T', ' ') ??
        '2099-12-31 23:59:59',
    segTimeStart: useTimeRange ? timeStart : '00:00:00',
    segTimeEnd: useTimeRange ? timeEnd : '23:59:59',
    context: remark,
    needAlarm: alarm,
    vehicleCode: vehicleCode,
  );

  factory WhitelistEntry.fromCameraRecord(
    CameraWhitelistRecord record,
    String id,
  ) {
    return WhitelistEntry(
      id: id,
      plate: record.plate,
      enabled: record.enable,
      expiresAt: DateTime.tryParse(record.overdueTime.replaceFirst(' ', 'T')),
      useTimeRange: record.segTimeStart != '00:00:00' ||
          record.segTimeEnd != '23:59:59',
      timeStart: record.segTimeStart,
      timeEnd: record.segTimeEnd,
      alarm: record.needAlarm,
      vehicleCode: record.vehicleCode,
      remark: record.context,
      devicePayloadJson: '',
      syncState: WhitelistSyncState.synced,
      lastSyncedAt: DateTime.now(),
    );
  }
}

class PlateRecord {
  final String id;
  final String plate;
  final String plateColor;
  final String direction;
  final String deviceName;
  final DateTime capturedAt;
  final String imagePath;
  final String remark;

  const PlateRecord({
    required this.id,
    required this.plate,
    this.plateColor = '',
    this.direction = '',
    this.deviceName = '',
    required this.capturedAt,
    this.imagePath = '',
    this.remark = '',
  });

  Map<String, dynamic> toMap() => {
    'id': id,
    'plate': plate,
    'plateColor': plateColor,
    'direction': direction,
    'deviceName': deviceName,
    'capturedAt': capturedAt.toIso8601String(),
    'imagePath': imagePath,
    'remark': remark,
  };

  factory PlateRecord.fromMap(Map<String, dynamic> map) => PlateRecord(
    id: map['id'] as String,
    plate: map['plate'] as String? ?? '',
    plateColor: map['plateColor'] as String? ?? '',
    direction: map['direction'] as String? ?? '',
    deviceName: map['deviceName'] as String? ?? '',
    capturedAt: DateTime.tryParse((map['capturedAt'] as String?) ?? '') ??
        DateTime.fromMillisecondsSinceEpoch(0),
    imagePath: map['imagePath'] as String? ?? '',
    remark: map['remark'] as String? ?? '',
  );
}

class RuleDraft {
  final String id;
  final String name;
  final bool enabled;
  final RuleDirection direction;
  final int triggerGap;
  final int minPlateWidth;
  final int maxPlateWidth;
  final String remark;

  const RuleDraft({
    required this.id,
    required this.name,
    this.enabled = true,
    this.direction = RuleDirection.any,
    this.triggerGap = 0,
    required this.minPlateWidth,
    required this.maxPlateWidth,
    this.remark = '',
  });

  Map<String, dynamic> toMap() => {
    'id': id,
    'name': name,
    'enabled': enabled ? 1 : 0,
    'direction': direction.name,
    'triggerGap': triggerGap,
    'minPlateWidth': minPlateWidth,
    'maxPlateWidth': maxPlateWidth,
    'remark': remark,
  };

  factory RuleDraft.fromMap(Map<String, dynamic> map) => RuleDraft(
    id: map['id'] as String,
    name: map['name'] as String? ?? '',
    enabled: (map['enabled'] as num?)?.toInt() != 0,
    direction: RuleDirection.values
            .where((d) => d.name == map['direction'])
            .isEmpty
        ? RuleDirection.any
        : RuleDirection.values.firstWhere((d) => d.name == map['direction']),
    triggerGap: (map['triggerGap'] as num?)?.toInt() ?? 0,
    minPlateWidth: (map['minPlateWidth'] as num?)?.toInt() ?? 0,
    maxPlateWidth: (map['maxPlateWidth'] as num?)?.toInt() ?? 0,
    remark: map['remark'] as String? ?? '',
  );
}

class ConfigDraft {
  final String id;
  final String deviceId;
  final ConfigKind kind;
  final String name;
  final String payloadJson;
  final DateTime updatedAt;

  const ConfigDraft({
    required this.id,
    required this.deviceId,
    required this.kind,
    required this.name,
    required this.payloadJson,
    required this.updatedAt,
  });

  Map<String, dynamic> toMap() => {
    'id': id,
    'deviceId': deviceId,
    'kind': kind.name,
    'name': name,
    'payloadJson': payloadJson,
    'updatedAt': updatedAt.toIso8601String(),
  };

  factory ConfigDraft.fromMap(Map<String, dynamic> map) => ConfigDraft(
    id: map['id'] as String,
    deviceId: map['deviceId'] as String? ?? '',
    kind: ConfigKind.values.where((k) => k.name == map['kind']).isEmpty
        ? ConfigKind.other
        : ConfigKind.values.firstWhere((k) => k.name == map['kind']),
    name: map['name'] as String? ?? '',
    payloadJson: map['payloadJson'] as String? ?? '',
    updatedAt: DateTime.tryParse((map['updatedAt'] as String?) ?? '') ??
        DateTime.fromMillisecondsSinceEpoch(0),
  );
}
