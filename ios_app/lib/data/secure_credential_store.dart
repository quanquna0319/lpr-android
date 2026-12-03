// 登录凭据安全存储：iOS Keychain（flutter_secure_storage），不落 SQLite 明文。
library;

import 'package:flutter_secure_storage/flutter_secure_storage.dart';

import '../../domain/models.dart';
import 'net/vz_http_client.dart';

class SecureCredentialStore {
  final FlutterSecureStorage _storage;

  SecureCredentialStore({FlutterSecureStorage? storage})
    : _storage = storage ?? const FlutterSecureStorage();

  String _key(String deviceId) => 'device_password_$deviceId';

  Future<void> save(Device device, String password) async {
    await _storage.write(key: _key(device.id), value: password);
    RuntimeCredentials.set(device.id, password);
  }

  Future<bool> has(Device device) async =>
      await _storage.read(key: _key(device.id)) != null;

  Future<bool> unlock(Device device) async {
    final password = await _storage.read(key: _key(device.id));
    if (password == null) return false;
    RuntimeCredentials.set(device.id, password);
    return true;
  }

  Future<void> forget(Device device) async {
    await _storage.delete(key: _key(device.id));
    RuntimeCredentials.forget(device.id);
  }
}
