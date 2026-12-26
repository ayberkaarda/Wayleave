<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.svg">
    <img src="docs/images/logo.svg" alt="Wayleave" width="320">
  </picture>
</p>

<p align="center"><strong>"Bu kullanıcı bu kaynakta bunu yapabilir mi, neden?" sorusunu kayıtlı ilişkilerden yanıtlayan yetkilendirme servisi.</strong></p>

<p align="center"><a href="README.md">English</a> | Türkçe</p>

> **Geliştirme sürüyor.** 6 fazın dördü bitti: ilişkiler, hesaplanan izinleri olan şema dili, yanıtını açıklayan kontrol, tutarlılık belirteçleri, listeler, süresi dolan ilişkiler, değişiklik akışı, gRPC ve Java istemci kitaplığı. Beşinci fazdan şema değişikliği ön izlemesi ile denetim günlüğü, ayrıca ölçümler, izler ve izleme panosu ve [ölçüm sonuçları](docs/benchmarks.md) hazır. Konsol sırada. [Plan](docs/architecture.md#phases) (İngilizce).

## Hızlı başlangıç

Docker ve Docker Compose gerekir.

```sh
git clone https://github.com/ayberkaarda/Wayleave.git
cd Wayleave
docker compose up --build --wait
```

```sh
KEY="Authorization: Bearer demo-admin-key-change-me-0123456789"
JSON="Content-Type: application/json"

SCHEMA='
  type user {}
  type group { relation member: user | group#member }
  type folder { relation viewer: user | group#member  permission view = viewer }
  type document {
    relation parent: folder
    relation banned: user
    permission view = parent->view - banned
  }'

curl -X PUT localhost:8080/v1/schema -H "$KEY" -H "$JSON" \
  -d "{\"source\": \"$(echo "$SCHEMA" | tr '\n' ' ')\"}"

curl localhost:8080/v1/relationships/write -H "$KEY" -H "$JSON" -d '{"changes": [
  {"operation": "TOUCH", "relationship": "document:roadmap#parent@folder:plans"},
  {"operation": "TOUCH", "relationship": "folder:plans#viewer@group:design#member"},
  {"operation": "TOUCH", "relationship": "group:design#member@user:anna"}]}'

curl localhost:8080/v1/check -H "$KEY" -H "$JSON" \
  -d '{"resource": "document:roadmap", "permission": "view", "subject": "user:anna"}'
```

Yanıt nedenini de söyler (boş alanlar burada gösterilmedi):

```json
{"allowed": true, "revision": 2, "token": "wt_...", "explanation": {
  "question": "document:roadmap#view", "rule": "parent->view - banned", "allowed": true, "because": [
    {"question": "document:roadmap#parent->view", "allowed": true, "path": ["document:roadmap#parent@folder:plans"], "because": [
      {"question": "folder:plans#view", "rule": "viewer", "allowed": true, "because": [
        {"question": "folder:plans#viewer", "allowed": true, "path": ["folder:plans#viewer@group:design#member", "group:design#member@user:anna"]}]}]},
    {"question": "document:roadmap#banned", "allowed": false}]}}
```

Her yazma bir belirteç döndürür. Bu belirteci taşıyan kontrol, hangi sunucuda çalışırsa çalışsın ve bellekte ne olursa olsun daha eski bir durumu kullanmaz:

```json
{"resource": "document:roadmap", "permission": "view", "subject": "user:anna",
 "consistency": {"mode": "AT_LEAST", "token": "wt_..."}}
```

`consistency` verilmezse kontrol en son durumu kullanır.

## Java uygulamasında

`client` modülü Java 21 ister. Spring Security ile izin bir anotasyondur:

```java
@Bean
WayleaveAuthorization wayleave() {
    return new WayleaveAuthorization(new WayleaveClient(URI.create("http://localhost:8080"), apiKey));
}

@Bean
static MethodSecurityExpressionHandler expressions(WayleaveAuthorization wayleave) {
    var handler = new DefaultMethodSecurityExpressionHandler();
    handler.setPermissionEvaluator(wayleave);
    return handler;
}

@GetMapping("/documents/{id}")
@PreAuthorize("hasPermission(#id, 'document', 'view')")
public Document document(@PathVariable String id) { ... }
```

Servis yanıt vermezse erişim reddedilir.

Her yazma, sırasıyla bir akıştan da gelir. Akış kesilirse son belirteçten devam eder:

```java
client.watch(lastToken, event -> index.apply(event.changes(), event.token()));
```

## gRPC

Kontrol, listeler, yazma ve izleme, aynı anahtar ve kurallarla 9090 numaralı bağlantı noktasında da vardır. İstemciler her dil için [authorization.proto](api/src/main/proto/wayleave/v1/authorization.proto) dosyasından üretilebilir:

```sh
grpcurl -plaintext -import-path api/src/main/proto -proto wayleave/v1/authorization.proto \
  -H "$KEY" -d '{"resource": "document:roadmap", "permission": "view", "subject": "user:anna"}' \
  localhost:9090 wayleave.v1.Authorization/Check
```

## Belgeler

[Mimari](docs/architecture.md), [işletim](docs/operations.md), [ölçümler](docs/benchmarks.md) ve [karar kayıtları](docs/adr) (İngilizce).

## Lisans

[MIT Lisansı](LICENSE) ile yayımlanır.
