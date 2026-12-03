// 本地 SQLite 存储，schema 对齐 Android Room 的 5 张表。
library;

import 'package:path/path.dart' as p;
import 'package:sqflite/sqflite.dart';
import 'package:uuid/uuid.dart';

import '../domain/models.dart';

class AppDatabase {
  AppDatabase._();
  static final AppDatabase instance = AppDatabase._();

  Database? _db;
  final Uuid _uuid = const Uuid();

  Future<Database> get database async {
    final existing = _db;
    if (existing != null) return existing;
    final directory = await getDatabasesPath();
    final path = p.join(directory, 'lpr_fieldconfig.db');
    final db = await openDatabase(
      path,
      version: 1,
      onCreate: (db, version) async {
        await db.execute('''
          CREATE TABLE devices (
            id TEXT PRIMARY KEY, name TEXT NOT NULL, parkingLot TEXT NOT NULL DEFAULT '',
            serialNumber TEXT NOT NULL DEFAULT '', host TEXT NOT NULL,
            httpPort INTEGER NOT NULL DEFAULT 80, busPort INTEGER NOT NULL DEFAULT 8131,
            username TEXT NOT NULL DEFAULT 'admin', passwordCiphertext TEXT NOT NULL DEFAULT '',
            status TEXT NOT NULL DEFAULT 'unknown', capabilities TEXT NOT NULL DEFAULT '',
            lastSeenAt TEXT, firmwareVersion TEXT,
            createdAt TEXT NOT NULL, updatedAt TEXT NOT NULL
          )
        ''');
        await db.execute('''
          CREATE TABLE plate_records (
            id TEXT PRIMARY KEY, plate TEXT NOT NULL, plateColor TEXT NOT NULL DEFAULT '',
            direction TEXT NOT NULL DEFAULT '', deviceName TEXT NOT NULL DEFAULT '',
            capturedAt TEXT NOT NULL, imagePath TEXT NOT NULL DEFAULT '',
            remark TEXT NOT NULL DEFAULT ''
          )
        ''');
        await db.execute('''
          CREATE TABLE whitelist_entries (
            id TEXT PRIMARY KEY, plate TEXT NOT NULL, enabled INTEGER NOT NULL DEFAULT 1,
            expiresAt TEXT, useTimeRange INTEGER NOT NULL DEFAULT 0,
            timeStart TEXT NOT NULL DEFAULT '00:00:00',
            timeEnd TEXT NOT NULL DEFAULT '23:59:59',
            alarm INTEGER NOT NULL DEFAULT 0, vehicleCode TEXT NOT NULL DEFAULT '',
            remark TEXT NOT NULL DEFAULT '', devicePayloadJson TEXT NOT NULL DEFAULT '',
            syncState TEXT NOT NULL DEFAULT 'local', lastSyncedAt TEXT
          )
        ''');
        await db.execute('''
          CREATE TABLE rule_drafts (
            id TEXT PRIMARY KEY, name TEXT NOT NULL, enabled INTEGER NOT NULL DEFAULT 1,
            direction TEXT NOT NULL DEFAULT 'any', triggerGap INTEGER NOT NULL DEFAULT 0,
            minPlateWidth INTEGER NOT NULL, maxPlateWidth INTEGER NOT NULL,
            remark TEXT NOT NULL DEFAULT ''
          )
        ''');
        await db.execute('''
          CREATE TABLE config_drafts (
            id TEXT PRIMARY KEY, deviceId TEXT NOT NULL, kind TEXT NOT NULL,
            name TEXT NOT NULL, payloadJson TEXT NOT NULL, updatedAt TEXT NOT NULL
          )
        ''');
      },
    );
    _db = db;
    return db;
  }

  String newId() => _uuid.v4();

  Future<List<Device>> listDevices() async {
    final rows = await (await database).query('devices', orderBy: 'updatedAt DESC');
    return rows.map(Device.fromMap).toList();
  }

  Future<void> saveDevice(Device device) async {
    await (await database).insert(
      'devices',
      device.toMap(),
      conflictAlgorithm: ConflictAlgorithm.replace,
    );
  }

  Future<void> deleteDevice(String id) async {
    await (await database).delete('devices', where: 'id = ?', whereArgs: [id]);
  }

  Future<List<WhitelistEntry>> listWhitelist() async {
    final rows = await (await database).query('whitelist_entries', orderBy: 'plate ASC');
    return rows.map(WhitelistEntry.fromMap).toList();
  }

  Future<void> saveWhitelist(WhitelistEntry entry) async {
    await (await database).insert(
      'whitelist_entries',
      entry.toMap(),
      conflictAlgorithm: ConflictAlgorithm.replace,
    );
  }

  Future<void> saveWhitelistAll(Iterable<WhitelistEntry> entries) async {
    final db = await database;
    await db.transaction((tx) async {
      for (final entry in entries) {
        await tx.insert(
          'whitelist_entries',
          entry.toMap(),
          conflictAlgorithm: ConflictAlgorithm.replace,
        );
      }
    });
  }

  Future<void> deleteWhitelist(String id) async {
    await (await database).delete(
      'whitelist_entries',
      where: 'id = ?',
      whereArgs: [id],
    );
  }

  Future<List<PlateRecord>> listPlateRecords() async {
    final rows = await (await database).query(
      'plate_records',
      orderBy: 'capturedAt DESC',
    );
    return rows.map(PlateRecord.fromMap).toList();
  }

  Future<void> savePlateRecord(PlateRecord record) async {
    await (await database).insert(
      'plate_records',
      record.toMap(),
      conflictAlgorithm: ConflictAlgorithm.replace,
    );
  }

  Future<void> deletePlateRecord(String id) async {
    await (await database).delete(
      'plate_records',
      where: 'id = ?',
      whereArgs: [id],
    );
  }

  Future<List<RuleDraft>> listRules() async {
    final rows = await (await database).query('rule_drafts', orderBy: 'name ASC');
    return rows.map(RuleDraft.fromMap).toList();
  }

  Future<void> saveRule(RuleDraft rule) async {
    await (await database).insert(
      'rule_drafts',
      rule.toMap(),
      conflictAlgorithm: ConflictAlgorithm.replace,
    );
  }

  Future<void> deleteRule(String id) async {
    await (await database).delete('rule_drafts', where: 'id = ?', whereArgs: [id]);
  }

  Future<List<ConfigDraft>> listConfigDrafts({String? deviceId}) async {
    final rows = await (await database).query(
      'config_drafts',
      where: deviceId == null ? null : 'deviceId = ?',
      whereArgs: deviceId == null ? null : [deviceId],
      orderBy: 'updatedAt DESC',
    );
    return rows.map(ConfigDraft.fromMap).toList();
  }

  Future<void> saveConfigDraft(ConfigDraft draft) async {
    await (await database).insert(
      'config_drafts',
      draft.toMap(),
      conflictAlgorithm: ConflictAlgorithm.replace,
    );
  }

  Future<void> clearAll() async {
    final db = await database;
    await db.transaction((tx) async {
      for (final table in [
        'devices',
        'plate_records',
        'whitelist_entries',
        'rule_drafts',
        'config_drafts',
      ]) {
        await tx.delete(table);
      }
    });
  }
}
