#include <Arduino.h>
#include <ArduinoMqttClient.h>
#include <ArduinoJson.h>
#include <ESPmDNS.h>
#include <Preferences.h>
#include <WiFi.h>
#include <time.h>

#if __has_include("secrets.h")
#include "secrets.h"
#else
#include "secrets.example.h"
#endif

#ifndef MQTT_MDNS_HOST
#define MQTT_MDNS_HOST ""
#endif

namespace {
constexpr char FIRMWARE_VERSION[] = "esp32-relay-1.3.3";
constexpr unsigned long HEARTBEAT_INTERVAL_MS = 5000;
constexpr unsigned long TELEMETRY_INTERVAL_MS = 30000;
constexpr unsigned long MQTT_RECONNECT_INTERVAL_MS = 3000;
constexpr unsigned long WIFI_RECONNECT_INTERVAL_MS = 10000;
constexpr unsigned long WIFI_CONNECT_TIMEOUT_MS = 15000;
constexpr int MIN_DURATION_MS = 50;
constexpr int MAX_DURATION_MS = 120000;
constexpr size_t RESULT_HISTORY_SIZE = 8;

// 4-channel optocoupler relay module configured as Active-HIGH (jumpers on H):
// - OFF: OUTPUT + LOW  (0V)   -> relay de-energized (OFF)
// - ON : OUTPUT + HIGH (3.3V) -> relay energized (ON)
void setRelayOn(uint8_t pin) {
  pinMode(pin, OUTPUT);
  digitalWrite(pin, HIGH);
}

void setRelayOff(uint8_t pin) {
  pinMode(pin, OUTPUT);
  digitalWrite(pin, LOW);
}

struct SlotPin {
  const char* slotId;
  uint8_t pin;
};

const SlotPin SLOT_PINS[] = {
    {"91001", 5},
    {"91006", 18},
    {"91007", 19},
    {"91008", 21},
};
constexpr size_t SLOT_COUNT = sizeof(SLOT_PINS) / sizeof(SLOT_PINS[0]);

WiFiClient networkClient;
MqttClient mqtt(networkClient);
Preferences preferences;
unsigned long lastHeartbeatAt = 0;
unsigned long lastTelemetryAt = 0;
unsigned long lastReconnectAttemptAt = 0;
unsigned long lastWifiAttemptAt = 0;
bool wifiConnectedLogged = false;
bool rebootEventPublished = false;
bool mdnsStarted = false;
String currentWifiSsid = WIFI_SSID;
String currentWifiPassword = WIFI_PASSWORD;
String currentMqttHost = MQTT_HOST;
String currentMachineId = MACHINE_ID;
struct PendingCommand {
  bool ready = false;
  String commandId;
  String slotId;
  int slotNumber = 0;
  String action;
  int durationMs = 0;
  time_t expiresAt = 0;
};

struct ActiveDispense {
  bool active = false;
  String commandId;
  int pin = -1;
  int slotNumber = 0;
  unsigned long startedAt = 0;
  unsigned long durationMs = 0;
};

PendingCommand pendingCommand;
ActiveDispense activeDispense;
float remainingPercent[] = {100.0F, 100.0F, 100.0F, 100.0F};

String topic(const char* channel) {
  return "scentstation/" + currentMachineId + "/" + channel;
}

bool publishQos1(const char* channel, const char* json, size_t length) {
  if (!mqtt.connected() || mqtt.beginMessage(topic(channel), length, false, 1) != 1) return false;
  mqtt.write(reinterpret_cast<const uint8_t*>(json), length);
  return mqtt.endMessage() == 1;
}

String newMessageId() {
  uint8_t bytes[16];
  for (uint8_t& value : bytes) value = static_cast<uint8_t>(esp_random());
  bytes[6] = (bytes[6] & 0x0F) | 0x40;
  bytes[8] = (bytes[8] & 0x3F) | 0x80;
  char result[37];
  snprintf(result, sizeof(result),
           "%02x%02x%02x%02x-%02x%02x-%02x%02x-%02x%02x-%02x%02x%02x%02x%02x%02x",
           bytes[0], bytes[1], bytes[2], bytes[3], bytes[4], bytes[5], bytes[6], bytes[7],
           bytes[8], bytes[9], bytes[10], bytes[11], bytes[12], bytes[13], bytes[14], bytes[15]);
  return result;
}

bool clockReady() {
  return time(nullptr) > 1700000000;
}

String timestampNow() {
  time_t now = clockReady() ? time(nullptr) : static_cast<time_t>(1767225600UL + (millis() / 1000UL));
  struct tm utc {};
  gmtime_r(&now, &utc);
  char value[25];
  strftime(value, sizeof(value), "%Y-%m-%dT%H:%M:%SZ", &utc);
  return value;
}

time_t parseTimestamp(const char* value) {
  struct tm parsed {};
  if (value == nullptr) return 0;
  const char* rest = strptime(value, "%Y-%m-%dT%H:%M:%S", &parsed);
  if (rest == nullptr) return 0;
  if (*rest == '.') {
    rest++;
    if (*rest < '0' || *rest > '9') return 0;
    while (*rest >= '0' && *rest <= '9') rest++;
  }
  if (*rest != 'Z' || *(rest + 1) != '\0') return 0;
  return mktime(&parsed);
}

int pinForSlot(const String& slotId, int slotNumber = 0) {
  if (slotNumber >= 1 && slotNumber <= static_cast<int>(SLOT_COUNT)) {
    return SLOT_PINS[slotNumber - 1].pin;
  }
  for (const SlotPin& slot : SLOT_PINS) {
    if (slotId == slot.slotId) return slot.pin;
  }
  long numericId = slotId.toInt();
  if (numericId >= 1) {
    return SLOT_PINS[static_cast<size_t>((numericId - 1) % SLOT_COUNT)].pin;
  }
  return -1;
}

int indexForSlot(const String& slotId) {
  for (size_t index = 0; index < SLOT_COUNT; index++) {
    if (slotId == SLOT_PINS[index].slotId) return static_cast<int>(index);
  }
  return -1;
}

void publishResponse(const String& commandId, const char* status, const String& details) {
  JsonDocument document;
  document["schemaVersion"] = 1;
  document["messageId"] = newMessageId();
  document["machineId"] = currentMachineId;
  document["type"] = "COMMAND_RESPONSE";
  document["timestamp"] = timestampNow();
  JsonObject payload = document["payload"].to<JsonObject>();
  payload["commandId"] = commandId;
  payload["status"] = status;
  payload["details"] = details;

  char json[768];
  size_t length = serializeJson(document, json, sizeof(json));
  publishQos1("response", json, length);
}

String resultKey(const char* prefix, size_t index) {
  return String(prefix) + index;
}

int storedResultIndex(const String& commandId) {
  for (size_t index = 0; index < RESULT_HISTORY_SIZE; index++) {
    if (preferences.getString(resultKey("commandId", index).c_str(), "") == commandId) {
      return static_cast<int>(index);
    }
  }
  return -1;
}

void rememberResult(const String& commandId, const char* status, const String& details) {
  int existing = storedResultIndex(commandId);
  size_t index = existing >= 0 ? static_cast<size_t>(existing)
      : preferences.getUChar("resultNext", 0) % RESULT_HISTORY_SIZE;
  preferences.putString(resultKey("commandId", index).c_str(), commandId);
  preferences.putString(resultKey("status", index).c_str(), status);
  preferences.putString(resultKey("details", index).c_str(), details.substring(0, 200));
  if (existing < 0) preferences.putUChar("resultNext", (index + 1) % RESULT_HISTORY_SIZE);
}

void replayIfDuplicate(const String& commandId, bool& duplicate) {
  int index = storedResultIndex(commandId);
  duplicate = index >= 0;
  if (!duplicate) return;
  String status = preferences.getString(resultKey("status", index).c_str(), "UNKNOWN");
  String details = preferences.getString(resultKey("details", index).c_str(),
      "Stored command result replayed");
  Serial.printf("Duplicate command ignored, replaying %s: id=%s\n",
      status.c_str(), commandId.c_str());
  publishResponse(commandId, status.c_str(), details);
}

void queueCommandFromMqtt(byte* bytes, unsigned int length) {
  JsonDocument document;
  if (deserializeJson(document, bytes, length) != DeserializationError::Ok) return;
  if (document["schemaVersion"].as<int>() != 1
      || document["machineId"].as<String>() != currentMachineId
      || document["type"].as<String>() != "DISPENSE_COMMAND") return;

  JsonObject payload = document["payload"];
  String commandId = payload["commandId"].as<String>();
  if (commandId.isEmpty()) return;

  // Ignore duplicate of currently running or already queued command immediately
  if (activeDispense.active && activeDispense.commandId == commandId) return;
  if (pendingCommand.ready && pendingCommand.commandId == commandId) return;

  pendingCommand.commandId = commandId;
  pendingCommand.slotId = payload["slotId"].as<String>();
  pendingCommand.slotNumber = payload["slotNumber"] | 0;
  pendingCommand.action = payload["action"].as<String>();
  pendingCommand.durationMs = payload["durationMs"].as<int>();
  pendingCommand.expiresAt = parseTimestamp(payload["expiresAt"].as<const char*>());
  pendingCommand.ready = true;
}

void processPendingCommand() {
  if (!pendingCommand.ready) return;
  PendingCommand cmd = pendingCommand;
  pendingCommand.ready = false;

  Serial.printf("Command received: id=%s slot=%s slotNumber=%d duration=%dms\n",
      cmd.commandId.c_str(), cmd.slotId.c_str(), cmd.slotNumber, cmd.durationMs);

  bool duplicate = false;
  replayIfDuplicate(cmd.commandId, duplicate);
  if (duplicate) return;

  if (cmd.action == "ALL_ON" || cmd.action == "ALL_OFF") {
    for (const SlotPin& slot : SLOT_PINS) {
      if (cmd.action == "ALL_ON") setRelayOn(slot.pin);
      else setRelayOff(slot.pin);
    }
    Serial.printf("ALL RELAYS %s\n", cmd.action == "ALL_ON" ? "ON" : "OFF");
    publishResponse(cmd.commandId, "DISPENSED",
        cmd.action == "ALL_ON" ? "All relays turned ON" : "All relays turned OFF");
    return;
  }

  if (activeDispense.active) {
    publishResponse(cmd.commandId, "FAILED", "Another dispense cycle is already in progress");
    return;
  }

  int pin = pinForSlot(cmd.slotId, cmd.slotNumber);
  if (cmd.action != "DISPENSE" || pin < 0 || cmd.durationMs < MIN_DURATION_MS
      || cmd.durationMs > MAX_DURATION_MS) {
    rememberResult(cmd.commandId, "FAILED", "Invalid slot, action, or duration");
    publishResponse(cmd.commandId, "FAILED", "Invalid slot, action, or duration");
    return;
  }
  if (clockReady() && (cmd.expiresAt == 0 || time(nullptr) > cmd.expiresAt)) {
    rememberResult(cmd.commandId, "EXPIRED", "Command expired before execution");
    publishResponse(cmd.commandId, "EXPIRED", "Command expired before execution");
    return;
  }

  // Record in NVS BEFORE publishing ACK so any retry is guaranteed to be deduplicated
  rememberResult(cmd.commandId, "UNKNOWN", "ESP32 restarted during dispense command");
  activeDispense.active = true;
  activeDispense.commandId = cmd.commandId;
  activeDispense.pin = pin;
  activeDispense.slotNumber = cmd.slotNumber;
  activeDispense.startedAt = millis();
  activeDispense.durationMs = static_cast<unsigned long>(cmd.durationMs);

  Serial.printf("RELAY ON: slotNumber=%d GPIO %d (%dms)\n", cmd.slotNumber, pin, cmd.durationMs);
  setRelayOn(pin);
  publishResponse(cmd.commandId, "ACKNOWLEDGED", "ESP32 accepted relay dispense command");
}

void updateActiveDispense() {
  if (!activeDispense.active) return;
  if (millis() - activeDispense.startedAt < activeDispense.durationMs) return;

  setRelayOff(activeDispense.pin);
  Serial.printf("RELAY OFF: slotNumber=%d GPIO %d\n", activeDispense.slotNumber, activeDispense.pin);

  String finishedId = activeDispense.commandId;
  activeDispense.active = false;
  activeDispense.commandId = "";
  activeDispense.pin = -1;

  rememberResult(finishedId, "DISPENSED", "Relay dispense cycle completed");
  publishResponse(finishedId, "DISPENSED", "Relay dispense cycle completed");
}

void mqttCallback(int messageSize) {
  if (messageSize <= 0 || messageSize > 1024) {
    while (mqtt.available()) mqtt.read();
    return;
  }
  String receivedTopic = mqtt.messageTopic();
  byte payload[1024];
  size_t length = 0;
  while (mqtt.available() && length < sizeof(payload)) {
    payload[length++] = static_cast<byte>(mqtt.read());
  }
  if (receivedTopic == topic("command")) queueCommandFromMqtt(payload, length);
}

void publishHeartbeat() {
  if (!mqtt.connected()) return;
  JsonDocument document;
  document["schemaVersion"] = 1;
  document["messageId"] = newMessageId();
  document["machineId"] = currentMachineId;
  document["type"] = "HEARTBEAT";
  document["timestamp"] = timestampNow();
  JsonObject payload = document["payload"].to<JsonObject>();
  payload["status"] = "ONLINE";
  payload["uptimeSeconds"] = millis() / 1000;
  payload["firmwareVersion"] = FIRMWARE_VERSION;

  char json[512];
  size_t length = serializeJson(document, json, sizeof(json));
  publishQos1("heartbeat", json, length);
}

void publishTelemetry() {
  if (!mqtt.connected()) return;
  JsonDocument document;
  document["schemaVersion"] = 1;
  document["messageId"] = newMessageId();
  document["machineId"] = currentMachineId;
  document["type"] = "TELEMETRY";
  document["timestamp"] = timestampNow();
  JsonArray readings = document["payload"]["slots"].to<JsonArray>();
  for (size_t index = 0; index < SLOT_COUNT; index++) {
    JsonObject reading = readings.add<JsonObject>();
    reading["slotId"] = SLOT_PINS[index].slotId;
    reading["remainingPercent"] = remainingPercent[index];
    reading["sensorStatus"] = "NORMAL";
  }

  char json[1024];
  size_t length = serializeJson(document, json, sizeof(json));
  publishQos1("telemetry", json, length);
}

void publishDeviceEvent(const char* eventType, const char* details) {
  if (!mqtt.connected()) return;
  JsonDocument document;
  document["schemaVersion"] = 1;
  document["messageId"] = newMessageId();
  document["machineId"] = currentMachineId;
  document["type"] = "DEVICE_EVENT";
  document["timestamp"] = timestampNow();
  JsonObject payload = document["payload"].to<JsonObject>();
  payload["eventType"] = eventType;
  payload["details"] = details;

  char json[512];
  size_t length = serializeJson(document, json, sizeof(json));
  if (publishQos1("event", json, length)) {
    Serial.printf("Event sent: type=%s\n", eventType);
  }
}

void publishDeviceAlert(const String& alertType, const String& severity,
                        const String& slotId, const String& summary) {
  if (!mqtt.connected()) return;
  JsonDocument document;
  document["schemaVersion"] = 1;
  document["messageId"] = newMessageId();
  document["machineId"] = currentMachineId;
  document["type"] = "DEVICE_ALERT";
  document["timestamp"] = timestampNow();
  JsonObject payload = document["payload"].to<JsonObject>();
  payload["alertType"] = alertType;
  payload["severity"] = severity;
  if (!slotId.isEmpty()) {
    payload["slotId"] = slotId;
  }
  payload["summary"] = summary;

  char json[768];
  size_t length = serializeJson(document, json, sizeof(json));
  if (publishQos1("alert", json, length)) {
    Serial.printf("Alert sent: type=%s severity=%s slot=%s\n",
        alertType.c_str(), severity.c_str(), slotId.isEmpty() ? "-" : slotId.c_str());
  }
}

void printStatusJson() {
  JsonDocument doc;
  doc["type"] = "STATUS";
  doc["machineId"] = currentMachineId;
  doc["firmwareVersion"] = FIRMWARE_VERSION;
  doc["wifiConnected"] = WiFi.status() == WL_CONNECTED;
  doc["ssid"] = currentWifiSsid;
  doc["ip"] = WiFi.status() == WL_CONNECTED ? WiFi.localIP().toString() : "";
  doc["rssi"] = WiFi.status() == WL_CONNECTED ? WiFi.RSSI() : 0;
  doc["mqttConnected"] = mqtt.connected();
  doc["mqttHost"] = currentMqttHost;
  Serial.println();
  Serial.print("@@JSON:");
  serializeJson(doc, Serial);
  Serial.println();
}

void printWifiScanJson() {
  int count = WiFi.scanNetworks(false, false);
  JsonDocument doc;
  doc["type"] = "WIFI_LIST";
  JsonArray networks = doc["networks"].to<JsonArray>();
  String seen[15];
  size_t seenCount = 0;
  for (int i = 0; i < count && seenCount < 15; i++) {
    String ssid = WiFi.SSID(i);
    ssid.trim();
    if (ssid.isEmpty()) continue;
    bool duplicate = false;
    for (size_t j = 0; j < seenCount; j++) {
      if (seen[j] == ssid) {
        duplicate = true;
        break;
      }
    }
    if (duplicate) continue;
    seen[seenCount++] = ssid;
    JsonObject item = networks.add<JsonObject>();
    item["ssid"] = ssid;
    item["rssi"] = WiFi.RSSI(i);
    item["secured"] = WiFi.encryptionType(i) != WIFI_AUTH_OPEN;
  }
  WiFi.scanDelete();
  Serial.println();
  Serial.print("@@JSON:");
  serializeJson(doc, Serial);
  Serial.println();
}

bool connectWifiBlocking(unsigned long timeoutMs);
void connectMqtt();

void handleWifiProvisionCommand(const String& rawArgs) {
  int firstSep = rawArgs.indexOf('|');
  String ssid;
  String password;
  String brokerHint;
  if (firstSep < 0) {
    ssid = rawArgs;
  } else {
    ssid = rawArgs.substring(0, firstSep);
    int secondSep = rawArgs.indexOf('|', firstSep + 1);
    if (secondSep < 0) {
      password = rawArgs.substring(firstSep + 1);
    } else {
      password = rawArgs.substring(firstSep + 1, secondSep);
      brokerHint = rawArgs.substring(secondSep + 1);
      brokerHint.trim();
    }
  }
  ssid.trim();
  if (ssid.isEmpty()) {
    JsonDocument doc;
    doc["type"] = "WIFI_RESULT";
    doc["ok"] = false;
    doc["error"] = "Wi-Fi SSID khong duoc de trong";
    Serial.println();
    Serial.print("@@JSON:");
    serializeJson(doc, Serial);
    Serial.println();
    return;
  }

  currentWifiSsid = ssid;
  currentWifiPassword = password;
  preferences.putString("wifiSsid", currentWifiSsid);
  preferences.putString("wifiPass", currentWifiPassword);
  if (!brokerHint.isEmpty()) {
    currentMqttHost = brokerHint;
    preferences.putString("mqttHost", currentMqttHost);
  }

  if (mqtt.connected()) mqtt.stop();
  WiFi.disconnect(false, false);
  delay(150);
  wifiConnectedLogged = false;
  bool connected = connectWifiBlocking(12000);
  if (connected) {
    lastReconnectAttemptAt = 0;
  }

  JsonDocument doc;
  doc["type"] = "WIFI_RESULT";
  doc["ok"] = connected;
  doc["ssid"] = currentWifiSsid;
  doc["ip"] = connected ? WiFi.localIP().toString() : "";
  doc["mqttConnected"] = false;
  doc["mqttHost"] = currentMqttHost;
  if (!connected) {
    doc["error"] = "Khong ket noi duoc Wi-Fi '" + currentWifiSsid + "'. Kiem tra ten mang hoac mat khau.";
  }
  Serial.println();
  Serial.print("@@JSON:");
  serializeJson(doc, Serial);
  Serial.println();
  Serial.flush();
}

void handleSerialDemo() {
  if (!Serial.available()) return;
  String line = Serial.readStringUntil('\n');
  line.trim();
  if (line.isEmpty()) return;
  if (line == "ALL_ON") {
    for (const SlotPin& slot : SLOT_PINS) {
      setRelayOn(slot.pin);
    }
    Serial.println("ALL_ON: 4 Relays ON");
    return;
  }
  if (line == "ALL_OFF") {
    for (const SlotPin& slot : SLOT_PINS) {
      setRelayOff(slot.pin);
    }
    Serial.println("ALL_OFF: 4 Relays OFF");
    return;
  }
  if (line.startsWith("TEST ")) {
    String args = line.substring(5);
    args.trim();
    int space = args.indexOf(' ');
    int channel = (space < 0 ? args : args.substring(0, space)).toInt();
    int ms = space < 0 ? 2000 : args.substring(space + 1).toInt();
    if (channel < 1 || channel > static_cast<int>(SLOT_COUNT) || ms < MIN_DURATION_MS || ms > MAX_DURATION_MS) {
      Serial.println("Use: TEST <1-4> [durationMs]");
      return;
    }
    uint8_t pin = SLOT_PINS[channel - 1].pin;
    Serial.printf("TEST channel %d (GPIO %d) ON for %dms\n", channel, pin, ms);
    setRelayOn(pin);
    delay(ms);
    setRelayOff(pin);
    Serial.printf("TEST channel %d (GPIO %d) OFF\n", channel, pin);
    return;
  }
  if (line == "STATUS") {
    printStatusJson();
    return;
  }
  if (line == "SCAN_WIFI") {
    printWifiScanJson();
    return;
  }
  if (line.startsWith("WIFI ")) {
    handleWifiProvisionCommand(line.substring(5));
    return;
  }
  if (line.startsWith("LEVEL ")) {
    int separator = line.indexOf(' ', 6);
    if (separator < 0) return;
    String slotId = line.substring(6, separator);
    float value = line.substring(separator + 1).toFloat();
    int index = indexForSlot(slotId);
    if (index < 0 || value < 0 || value > 100) {
      Serial.println("Invalid slotId or level");
      return;
    }
    remainingPercent[index] = value;
    publishTelemetry();
    Serial.printf("Telemetry sent: slot=%s remaining=%.2f%%\n", slotId.c_str(), value);
    return;
  }
  if (line.startsWith("ALERT ")) {
    String args = line.substring(6);
    args.trim();
    int firstSpace = args.indexOf(' ');
    if (firstSpace < 0) {
      Serial.println("Use: ALERT <alertType> <severity> [slotId]");
      return;
    }
    String alertType = args.substring(0, firstSpace);
    String rest = args.substring(firstSpace + 1);
    rest.trim();
    int secondSpace = rest.indexOf(' ');
    String severity = secondSpace < 0 ? rest : rest.substring(0, secondSpace);
    String slotId = secondSpace < 0 ? "" : rest.substring(secondSpace + 1);
    slotId.trim();
    String summary = "ESP32 reported " + alertType
        + (slotId.isEmpty() ? "" : " on slot " + slotId);
    publishDeviceAlert(alertType, severity, slotId, summary);
    return;
  }
  if (line.startsWith("MACHINE ")) {
    String nextMachineId = line.substring(8);
    nextMachineId.trim();
    if (nextMachineId.isEmpty()) {
      Serial.println("Use: MACHINE <machineId>");
      return;
    }
    preferences.putString("machineId", nextMachineId);
    currentMachineId = nextMachineId;
    String clientId = "esp32-" + currentMachineId + "-"
        + String(static_cast<uint32_t>(ESP.getEfuseMac()), HEX);
    if (mqtt.connected()) mqtt.stop();
    mqtt.setId(clientId);
    lastReconnectAttemptAt = 0;
    rebootEventPublished = false;
    Serial.printf("Machine ID updated to %s (reconnecting MQTT...)\n", currentMachineId.c_str());
    return;
  }
  if (line.startsWith("BROKER ")) {
    String nextHost = line.substring(7);
    nextHost.trim();
    if (nextHost.isEmpty()) {
      Serial.println("Use: BROKER <ip-or-host>");
      return;
    }
    preferences.putString("mqttHost", nextHost);
    currentMqttHost = nextHost;
    if (mqtt.connected()) mqtt.stop();
    lastReconnectAttemptAt = 0;
    Serial.printf("MQTT broker updated to %s (reconnecting...)\n", currentMqttHost.c_str());
    return;
  }
  Serial.println("Use: STATUS | ALL_ON | ALL_OFF | MACHINE <id> | SCAN_WIFI | WIFI <ssid>|<pass>[|<broker>] | LEVEL <slotId> <0-100> | ALERT <type> <sev> [slot] | BROKER <ip>");
}

bool isSameSubnet(const IPAddress& candidate) {
  IPAddress local = WiFi.localIP();
  IPAddress mask = WiFi.subnetMask();
  for (int i = 0; i < 4; i++) {
    if ((candidate[i] & mask[i]) != (local[i] & mask[i])) return false;
  }
  return true;
}

String resolveMqttHost() {
  String mdnsName = String(MQTT_MDNS_HOST);
  mdnsName.trim();
  if (mdnsName.endsWith(".local")) {
    mdnsName = mdnsName.substring(0, mdnsName.length() - 6);
  }
  if (!mdnsName.isEmpty() && mdnsStarted) {
    IPAddress resolved = MDNS.queryHost(mdnsName.c_str(), 2000);
    if (resolved != INADDR_NONE && isSameSubnet(resolved)) {
      String ip = resolved.toString();
      if (ip != currentMqttHost) {
        Serial.printf("mDNS resolved %s.local -> %s\n", mdnsName.c_str(), ip.c_str());
        preferences.putString("mqttHost", ip);
      }
      return ip;
    }
  }
  String stored = preferences.getString("mqttHost", "");
  stored.trim();
  if (!stored.isEmpty()) return stored;
  return String(MQTT_HOST);
}

void onWifiConnected() {
  if (wifiConnectedLogged) return;
  wifiConnectedLogged = true;
  Serial.printf("\nWiFi connected (%s), IP=%s\n",
      currentWifiSsid.c_str(), WiFi.localIP().toString().c_str());
  configTime(0, 0, "pool.ntp.org", "time.google.com");
  if (mdnsStarted) {
    MDNS.end();
    mdnsStarted = false;
  }
  mdnsStarted = MDNS.begin("esp32-scentstation");
}

bool connectWifiBlocking(unsigned long timeoutMs) {
  WiFi.mode(WIFI_STA);
  WiFi.begin(currentWifiSsid.c_str(), currentWifiPassword.c_str());
  lastWifiAttemptAt = millis();
  unsigned long startedAt = millis();
  while (WiFi.status() != WL_CONNECTED && millis() - startedAt < timeoutMs) {
    delay(250);
    Serial.print('.');
  }
  if (WiFi.status() == WL_CONNECTED) {
    onWifiConnected();
    return true;
  }
  Serial.printf("\nWiFi connect timeout for SSID=%s\n", currentWifiSsid.c_str());
  return false;
}

void ensureWifiConnected() {
  if (WiFi.status() == WL_CONNECTED) {
    onWifiConnected();
    return;
  }
  wifiConnectedLogged = false;
  if (millis() - lastWifiAttemptAt >= WIFI_RECONNECT_INTERVAL_MS) {
    lastWifiAttemptAt = millis();
    Serial.printf("Reconnecting WiFi (%s)...\n", currentWifiSsid.c_str());
    WiFi.mode(WIFI_STA);
    WiFi.begin(currentWifiSsid.c_str(), currentWifiPassword.c_str());
  }
}

void connectMqtt() {
  if (WiFi.status() != WL_CONNECTED) return;
  if (mqtt.connected() || millis() - lastReconnectAttemptAt < MQTT_RECONNECT_INTERVAL_MS) return;
  lastReconnectAttemptAt = millis();
  currentMqttHost = resolveMqttHost();
  if (mqtt.connect(currentMqttHost.c_str(), MQTT_PORT)) {
    mqtt.subscribe(topic("command"), 1);
    Serial.printf("MQTT connected to %s:%d\n", currentMqttHost.c_str(), MQTT_PORT);
    publishHeartbeat();
    publishTelemetry();
  } else {
    Serial.printf("MQTT connection to %s:%d failed, code=%d\n",
        currentMqttHost.c_str(), MQTT_PORT, mqtt.connectError());
  }
}
}  // namespace

void setup() {
  Serial.begin(115200);
  setenv("TZ", "UTC0", 1);
  tzset();
  for (const SlotPin& slot : SLOT_PINS) {
    setRelayOff(slot.pin);
  }
  preferences.begin("scentstation", false);
  String storedSsid = preferences.getString("wifiSsid", "");
  storedSsid.trim();
  if (!storedSsid.isEmpty()) {
    currentWifiSsid = storedSsid;
    currentWifiPassword = preferences.getString("wifiPass", "");
  }
  String storedHost = preferences.getString("mqttHost", "");
  storedHost.trim();
  if (!storedHost.isEmpty()) {
    currentMqttHost = storedHost;
  }
  String storedMachineId = preferences.getString("machineId", "");
  storedMachineId.trim();
  if (!storedMachineId.isEmpty()) {
    currentMachineId = storedMachineId;
  }
  connectWifiBlocking(WIFI_CONNECT_TIMEOUT_MS);
  String clientId = "esp32-" + currentMachineId + "-"
      + String(static_cast<uint32_t>(ESP.getEfuseMac()), HEX);
  mqtt.setId(clientId);
  mqtt.setUsernamePassword(MQTT_USERNAME, MQTT_PASSWORD);
  mqtt.setCleanSession(true);
  mqtt.setKeepAliveInterval(30 * 1000);
  mqtt.setConnectionTimeout(10 * 1000);
  mqtt.setTxPayloadSize(1024);
  mqtt.onMessage(mqttCallback);
}

void loop() {
  updateActiveDispense();
  handleSerialDemo();
  ensureWifiConnected();
  connectMqtt();
  mqtt.poll();
  processPendingCommand();
  updateActiveDispense();
  if (!rebootEventPublished && mqtt.connected() && clockReady()) {
    publishDeviceEvent("DEVICE_REBOOTED", "ESP32 booted and connected to MQTT");
    rebootEventPublished = true;
  }
  if (mqtt.connected() && millis() - lastHeartbeatAt >= HEARTBEAT_INTERVAL_MS) {
    lastHeartbeatAt = millis();
    publishHeartbeat();
  }
  if (mqtt.connected() && millis() - lastTelemetryAt >= TELEMETRY_INTERVAL_MS) {
    lastTelemetryAt = millis();
    publishTelemetry();
  }
  delay(10);
}
