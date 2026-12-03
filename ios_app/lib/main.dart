import 'package:flutter/material.dart';

import 'data/database.dart';
import 'data/secure_credential_store.dart';
import 'ui/app.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(
    LprApp(
      database: AppDatabase.instance,
      credentials: SecureCredentialStore(),
    ),
  );
}
