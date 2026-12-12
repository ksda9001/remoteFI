String? tailnetEndpoint(String input, {bool allowPort = true}) {
  final value = input.trim();
  final endpoint = value.split(':');
  if (endpoint.length > (allowPort ? 2 : 1)) return null;

  final parts = endpoint.first.split('.');
  final octet = RegExp(r'^(0|[1-9][0-9]{0,2})$');
  if (parts.length != 4 ||
      !parts.every((part) => octet.hasMatch(part) && int.parse(part) <= 255) ||
      parts[0] != '100') {
    return null;
  }
  final second = int.parse(parts[1]);
  if (second < 64 || second > 127) return null;

  if (endpoint.length == 2) {
    final port = int.tryParse(endpoint.last);
    if (port == null ||
        port < 1 ||
        port > 65535 ||
        port.toString() != endpoint.last) return null;
  }
  return value;
}
