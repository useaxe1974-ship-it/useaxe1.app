import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

const _channel = MethodChannel('com.example.mustanadati/storage');

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(const MustanadatiApp());
}

class MustanadatiApp extends StatelessWidget {
  const MustanadatiApp({super.key});

  @override
  Widget build(BuildContext context) {
    const teal = Color(0xFF087E8B);
    return MaterialApp(
      debugShowCheckedModeBanner: false,
      title: 'مستنداتي الشخصية',
      theme: ThemeData(
        colorScheme: ColorScheme.fromSeed(seedColor: teal),
        scaffoldBackgroundColor: const Color(0xFFF5F7FA),
        useMaterial3: true,
        inputDecorationTheme: InputDecorationTheme(
          filled: true,
          fillColor: Colors.white,
          border: OutlineInputBorder(
            borderRadius: BorderRadius.circular(12),
            borderSide: const BorderSide(color: Color(0xFFD9E1E8)),
          ),
          enabledBorder: OutlineInputBorder(
            borderRadius: BorderRadius.circular(12),
            borderSide: const BorderSide(color: Color(0xFFD9E1E8)),
          ),
        ),
      ),
      builder: (context, child) => Directionality(
        textDirection: TextDirection.rtl,
        child: child ?? const SizedBox.shrink(),
      ),
      home: const DocumentsHome(),
    );
  }
}

class DocumentsHome extends StatefulWidget {
  const DocumentsHome({super.key});

  @override
  State<DocumentsHome> createState() => _DocumentsHomeState();
}

class _DocumentsHomeState extends State<DocumentsHome> {
  final _nameController = TextEditingController();
  final _dateController = TextEditingController();
  final _passwordController = TextEditingController();
  final _confirmController = TextEditingController();
  final _records = <Map<String, dynamic>>[];

  bool _loading = true;
  bool _unlocked = false;
  bool _setupPassword = false;
  bool _working = false;
  String? _editingId;
  Map<String, dynamic>? _pendingPdf;
  String? _startupError;

  @override
  void initState() {
    super.initState();
    _initialize();
  }

  @override
  void dispose() {
    _nameController.dispose();
    _dateController.dispose();
    _passwordController.dispose();
    _confirmController.dispose();
    super.dispose();
  }

  Future<void> _initialize() async {
    try {
      final hasPassword = await _channel.invokeMethod<bool>('hasPassword') ?? false;
      final loaded = await _channel.invokeListMethod<dynamic>('loadRecords') ?? [];
      if (!mounted) return;
      setState(() {
        _records
          ..clear()
          ..addAll(loaded.map((item) => Map<String, dynamic>.from(item as Map)));
        _setupPassword = !hasPassword;
        _loading = false;
      });
    } on PlatformException catch (error) {
      if (!mounted) return;
      setState(() {
        _loading = false;
        _startupError = error.message ?? 'تعذر تحميل بيانات التطبيق.';
      });
    }
  }

  Future<void> _submitPassword() async {
    final password = _passwordController.text;
    if (password.length < 6) {
      _showMessage('كلمة السر يجب ألا تقل عن 6 أحرف.');
      return;
    }
    if (_setupPassword && password != _confirmController.text) {
      _showMessage('كلمتا السر غير متطابقتين.');
      return;
    }

    setState(() => _working = true);
    try {
      final accepted = _setupPassword
          ? await _channel.invokeMethod<bool>('setPassword', {'password': password}) ?? false
          : await _channel.invokeMethod<bool>('verifyPassword', {'password': password}) ?? false;
      if (!mounted) return;
      if (!accepted) {
        _passwordController.clear();
        _showMessage('كلمة السر غير صحيحة.');
        return;
      }
      setState(() => _unlocked = true);
    } on PlatformException catch (error) {
      _showMessage(error.message ?? 'تعذر التحقق من كلمة السر.');
    } finally {
      if (mounted) setState(() => _working = false);
    }
  }

  Future<void> _chooseDate() async {
    final now = DateTime.now();
    final initial = _parseDate(_dateController.text) ?? now;
    final selected = await showDatePicker(
      context: context,
      initialDate: initial,
      firstDate: DateTime(1900),
      lastDate: DateTime(2200),
      helpText: 'اختر تاريخ الانتهاء',
      cancelText: 'إلغاء',
      confirmText: 'اختيار',
    );
    if (selected != null) {
      _dateController.text =
          '${selected.day.toString().padLeft(2, '0')}/${selected.month.toString().padLeft(2, '0')}/${selected.year}';
    }
  }

  DateTime? _parseDate(String value) {
    final pieces = value.split('/');
    if (pieces.length != 3) return null;
    final day = int.tryParse(pieces[0]);
    final month = int.tryParse(pieces[1]);
    final year = int.tryParse(pieces[2]);
    if (day == null || month == null || year == null) return null;
    return DateTime(year, month, day);
  }

  int? _daysUntilExpiry(String value) {
    final expiry = _parseDate(value);
    if (expiry == null) return null;
    final now = DateTime.now();
    final today = DateTime.utc(now.year, now.month, now.day);
    final expiryDate = DateTime.utc(expiry.year, expiry.month, expiry.day);
    return expiryDate.difference(today).inDays;
  }

  Future<void> _pickPdf() async {
    try {
      final picked = await _channel.invokeMapMethod<String, dynamic>('pickPdf');
      if (picked == null || !mounted) return;
      setState(() => _pendingPdf = Map<String, dynamic>.from(picked));
    } on PlatformException catch (error) {
      _showMessage(error.message ?? 'تعذر اختيار الملف.');
    }
  }

  Future<void> _saveDocument() async {
    final name = _nameController.text.trim();
    final expiry = _dateController.text.trim();
    if (name.isEmpty || expiry.isEmpty) {
      _showMessage(name.isEmpty ? 'اكتب اسم المستند.' : 'اختر تاريخ الانتهاء.');
      return;
    }
    final existingIndex = _records.indexWhere((item) => item['id'] == _editingId);
    final oldRecord = existingIndex < 0 ? null : _records[existingIndex];
    final record = <String, dynamic>{
      'id': _editingId ?? DateTime.now().microsecondsSinceEpoch.toString(),
      'name': name,
      'expiry': expiry,
      'pdfName': _pendingPdf?['pdfName'] ?? oldRecord?['pdfName'],
      'pdfLabel': _pendingPdf?['displayName'] ?? oldRecord?['pdfLabel'],
    };

    setState(() {
      if (existingIndex < 0) {
        _records.add(record);
      } else {
        _records[existingIndex] = record;
      }
      _clearForm();
    });
    try {
      await _persistRecords();
      _showMessage('تم حفظ بيانات المستند.');
    } on PlatformException catch (error) {
      _showMessage(error.message ?? 'تعذر حفظ بيانات المستند.');
    }
  }

  Future<void> _persistRecords() async {
    await _channel.invokeMethod<void>('saveRecords', {'records': _records});
  }

  void _editRecord(Map<String, dynamic> record) {
    setState(() {
      _editingId = record['id'] as String;
      _nameController.text = record['name'] as String;
      _dateController.text = record['expiry'] as String;
      _pendingPdf = null;
    });
  }

  Future<void> _deleteRecord(Map<String, dynamic> record) async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('حذف السجل'),
        content: Text('هل تريد حذف "${record['name']}"؟'),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('إلغاء'),
          ),
          TextButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('حذف', style: TextStyle(color: Colors.red)),
          ),
        ],
      ),
    );
    if (confirmed != true || !mounted) return;

    final index = _records.indexWhere((item) => item['id'] == record['id']);
    if (index < 0) return;
    setState(() {
      _records.removeAt(index);
      if (_editingId == record['id']) _clearForm();
    });
    try {
      await _persistRecords();
    } on PlatformException catch (error) {
      if (!mounted) return;
      setState(() => _records.insert(index, record));
      _showMessage(error.message ?? 'تعذر حذف السجل.');
      return;
    }

    final pdfName = record['pdfName'] as String?;
    if (pdfName != null) {
      try {
        await _channel.invokeMethod<void>('deletePdf', {'pdfName': pdfName});
      } on PlatformException {
        _showMessage('تم حذف السجل، لكن تعذر حذف ملف PDF.');
        return;
      }
    }
    _showMessage('تم حذف السجل.');
  }

  void _clearForm() {
    _editingId = null;
    _pendingPdf = null;
    _nameController.clear();
    _dateController.clear();
  }

  Future<void> _openPdf(Map<String, dynamic> record) async {
    final name = record['pdfName'] as String?;
    if (name == null) {
      _showMessage('ارفع ملف PDF أولًا.');
      return;
    }
    try {
      await _channel.invokeMethod<void>('openPdf', {
        'pdfName': name,
        'title': record['name'] as String?,
      });
    } on PlatformException catch (error) {
      _showMessage(error.message ?? 'تعذر فتح ملف PDF.');
    }
  }

  Future<void> _createBackup() async {
    if (_records.isEmpty) {
      _showMessage('لا توجد مستندات لنسخها احتياطيًا.');
      return;
    }
    try {
      await _persistRecords();
      final saved = await _channel.invokeMethod<bool>('createBackup') ?? false;
      if (saved) _showMessage('تم حفظ النسخة الاحتياطية.');
    } on PlatformException catch (error) {
      _showMessage(error.message ?? 'تعذر إنشاء النسخة الاحتياطية.');
    }
  }

  Future<void> _restoreBackup() async {
    try {
      final restored = await _channel.invokeListMethod<dynamic>('restoreBackup');
      if (restored == null || !mounted) return;
      setState(() {
        _records
          ..clear()
          ..addAll(restored.map((item) => Map<String, dynamic>.from(item as Map)));
        _clearForm();
      });
      _showMessage('تمت استعادة ${_records.length} مستند.');
    } on PlatformException catch (error) {
      _showMessage(error.message ?? 'تعذرت استعادة النسخة الاحتياطية.');
    }
  }

  void _showMessage(String message) {
    if (!mounted) return;
    ScaffoldMessenger.of(context)
      ..hideCurrentSnackBar()
      ..showSnackBar(SnackBar(content: Text(message)));
  }

  @override
  Widget build(BuildContext context) {
    if (_loading) {
      return const Scaffold(body: Center(child: CircularProgressIndicator()));
    }
    if (_startupError != null) {
      return Scaffold(body: Center(child: Text(_startupError!)));
    }
    if (!_unlocked) return _buildPasswordScreen();
    return _buildDocumentsScreen();
  }

  Widget _buildPasswordScreen() {
    return Scaffold(
      body: Center(
        child: SingleChildScrollView(
          padding: const EdgeInsets.all(24),
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 420),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                const Icon(Icons.folder_copy_outlined, size: 64, color: Color(0xFF087E8B)),
                const SizedBox(height: 16),
                Text(
                  _setupPassword ? 'أنشئ كلمة سر للتطبيق' : 'مستنداتي الشخصية',
                  textAlign: TextAlign.center,
                  style: Theme.of(context).textTheme.headlineSmall?.copyWith(fontWeight: FontWeight.bold),
                ),
                const SizedBox(height: 8),
                Text(
                  _setupPassword ? 'ستحتاج إليها عند فتح التطبيق.' : 'أدخل كلمة السر للمتابعة.',
                  textAlign: TextAlign.center,
                ),
                const SizedBox(height: 24),
                TextField(
                  controller: _passwordController,
                  obscureText: true,
                  decoration: const InputDecoration(labelText: 'كلمة السر'),
                  onSubmitted: (_) => _submitPassword(),
                ),
                if (_setupPassword) ...[
                  const SizedBox(height: 12),
                  TextField(
                    controller: _confirmController,
                    obscureText: true,
                    decoration: const InputDecoration(labelText: 'تأكيد كلمة السر'),
                    onSubmitted: (_) => _submitPassword(),
                  ),
                ],
                const SizedBox(height: 20),
                FilledButton(
                  onPressed: _working ? null : _submitPassword,
                  child: Text(_working ? 'جارٍ التحقق...' : _setupPassword ? 'إنشاء وفتح التطبيق' : 'فتح التطبيق'),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  Widget _buildDocumentsScreen() {
    return Scaffold(
      appBar: AppBar(
        title: const Text('مستنداتي الشخصية'),
        centerTitle: true,
      ),
      body: ListView(
        padding: const EdgeInsets.fromLTRB(16, 8, 16, 28),
        children: [
          Text(
            'احفظ مستنداتك المهمة وتابع تواريخ انتهائها',
            style: Theme.of(context).textTheme.bodyMedium?.copyWith(color: Colors.blueGrey),
          ),
          const SizedBox(height: 16),
          Row(
            children: [
              Expanded(
                child: FilledButton.tonalIcon(
                  onPressed: _createBackup,
                  icon: const Icon(Icons.backup_outlined),
                  label: const Text('نسخ احتياطي'),
                ),
              ),
              const SizedBox(width: 8),
              Expanded(
                child: OutlinedButton.icon(
                  onPressed: _restoreBackup,
                  icon: const Icon(Icons.restore),
                  label: const Text('استعادة'),
                ),
              ),
            ],
          ),
          const SizedBox(height: 24),
          Text(
            _editingId == null ? 'بيانات المستند' : 'تعديل بيانات التسجيل',
            style: Theme.of(context).textTheme.titleLarge?.copyWith(fontWeight: FontWeight.bold),
          ),
          const SizedBox(height: 12),
          TextField(
            controller: _nameController,
            textInputAction: TextInputAction.next,
            decoration: const InputDecoration(labelText: 'اسم المستند'),
          ),
          const SizedBox(height: 12),
          TextField(
            controller: _dateController,
            readOnly: true,
            onTap: _chooseDate,
            decoration: const InputDecoration(
              labelText: 'تاريخ الانتهاء',
              suffixIcon: Icon(Icons.calendar_month),
            ),
          ),
          const SizedBox(height: 12),
          Row(
            children: [
              Expanded(
                child: OutlinedButton.icon(
                  onPressed: _pickPdf,
                  icon: const Icon(Icons.upload_file, size: 18),
                  label: Text(
                    _pendingPdf?['displayName'] as String? ?? 'رفع PDF',
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                  ),
                ),
              ),
              const SizedBox(width: 8),
              Expanded(
                child: FilledButton.icon(
                  onPressed: _saveDocument,
                  icon: const Icon(Icons.save_outlined, size: 18),
                  label: Text(_editingId == null ? 'حفظ' : 'تحديث'),
                ),
              ),
            ],
          ),
          if (_editingId != null && _pendingPdf == null)
            Padding(
              padding: const EdgeInsets.only(top: 6),
              child: Text(
                _records.firstWhere((item) => item['id'] == _editingId)['pdfName'] == null
                    ? 'لم يتم رفع ملف PDF'
                    : 'يوجد ملف PDF مرفق',
                style: Theme.of(context).textTheme.bodySmall,
              ),
            ),
          const SizedBox(height: 28),
          Text(
            'المستندات المسجلة',
            style: Theme.of(context).textTheme.titleLarge?.copyWith(fontWeight: FontWeight.bold),
          ),
          const SizedBox(height: 10),
          if (_records.isEmpty)
            const Padding(
              padding: EdgeInsets.symmetric(vertical: 24),
              child: Text('لا توجد مستندات بعد.', textAlign: TextAlign.center),
            ),
          for (var index = 0; index < _records.length; index++) ...[
            _recordCard(_records[index]),
            if (index < _records.length - 1) const Divider(height: 24),
          ],
        ],
      ),
    );
  }

  Widget _recordCard(Map<String, dynamic> record) {
    final hasPdf = record['pdfName'] != null;
    final daysLeft = _daysUntilExpiry(record['expiry'] as String);
    return Card(
      color: Colors.white,
      elevation: 0,
      shape: RoundedRectangleBorder(
        side: const BorderSide(color: Color(0xFFE1E7EC)),
        borderRadius: BorderRadius.circular(14),
      ),
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text(record['name'] as String, style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 17)),
            const SizedBox(height: 5),
            Text('تاريخ الانتهاء: ${record['expiry']}'),
            if (daysLeft != null) ...[
              const SizedBox(height: 3),
              Text(
                daysLeft > 0
                    ? 'متبقي للتجديد: $daysLeft يوم'
                    : daysLeft == 0
                        ? 'موعد التجديد اليوم'
                        : 'انتهى منذ ${daysLeft.abs()} يوم',
                style: TextStyle(
                  color: daysLeft <= 7 ? Colors.red.shade700 : Colors.blueGrey.shade700,
                  fontWeight: daysLeft <= 7 ? FontWeight.w600 : FontWeight.normal,
                ),
              ),
            ],
            const SizedBox(height: 4),
            Text(hasPdf ? 'مرفق: ${record['pdfLabel'] ?? 'ملف PDF'}' : 'لم يتم رفع ملف PDF'),
            const SizedBox(height: 10),
            Row(
              children: [
                Expanded(
                  child: OutlinedButton(
                    onPressed: () => _editRecord(record),
                    child: const Text('تعديل'),
                  ),
                ),
                const SizedBox(width: 8),
                Expanded(
                  child: OutlinedButton.icon(
                    onPressed: () => _deleteRecord(record),
                    icon: const Icon(Icons.delete_outline, size: 18),
                    label: const Text('حذف'),
                    style: OutlinedButton.styleFrom(foregroundColor: Colors.red.shade700),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 4),
            SizedBox(
              width: double.infinity,
              child: FilledButton.tonalIcon(
                onPressed: () => _openPdf(record),
                icon: const Icon(Icons.picture_as_pdf, size: 18),
                label: const Text('عرض المستند'),
              ),
            ),
          ],
        ),
      ),
    );
  }
}
