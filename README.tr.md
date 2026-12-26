<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.svg">
    <img src="docs/images/logo.svg" alt="Wayleave" width="320">
  </picture>
</p>

<p align="center"><strong>"Bu kullanıcı bu kaynakta bunu yapabilir mi, neden?" sorusunu kayıtlı ilişkilerden yanıtlayan yetkilendirme servisi.</strong></p>

<p align="center"><a href="README.md">English</a> | Türkçe</p>

> **Geliştirme sürüyor.** 6 fazın ilki bitti: ilişkiler, şema dili ve gruplar üzerinden kontrol. Tutarlılık belirteçleri, hesaplanan izinler ve konsol sırada. [Plan](docs/architecture.md#phases) (İngilizce).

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

curl -X PUT localhost:8080/v1/schema -H "$KEY" -H "$JSON" -d '{"source":
  "type user {} type group { relation member: user | group#member } type document { relation viewer: user | group#member }"}'

curl localhost:8080/v1/relationships/write -H "$KEY" -H "$JSON" -d '{"changes": [
  {"operation": "TOUCH", "relationship": "document:roadmap#viewer@group:design#member"},
  {"operation": "TOUCH", "relationship": "group:design#member@user:anna"}]}'

curl localhost:8080/v1/check -H "$KEY" -H "$JSON" \
  -d '{"resource": "document:roadmap", "relation": "viewer", "subject": "user:anna"}'
```

Yanıt, erişimi veren ilişkileri gösterir:

```json
{"allowed": true, "revision": 2,
 "path": ["document:roadmap#viewer@group:design#member", "group:design#member@user:anna"]}
```

## Belgeler

[Mimari](docs/architecture.md) ve [karar kayıtları](docs/adr) (İngilizce).

## Lisans

[MIT Lisansı](LICENSE) ile yayımlanır.
