<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.svg">
  <img src="docs/images/logo.svg" alt="Wayleave" width="340">
</picture>

**"Bu kullanıcı bu kaynakta bunu yapabilir mi, neden?" sorusunu kayıtlı ilişkilerden yanıtlayan yetkilendirme servisi. Yanıt hiçbir zaman izin verdiğinizden daha eski olmaz.**

[English](README.md) | Türkçe

[![CI](https://github.com/ayberkaarda/Wayleave/actions/workflows/ci.yml/badge.svg)](https://github.com/ayberkaarda/Wayleave/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

<img src="docs/images/check.png" alt="Wayleave konsolunda bir kontrol: mira yol haritasını görebiliyor. Yol, eng grubu ile company ve launch klasörlerinden geçerek belgeye ulaşıyor; altında belgeyi görebilen herkes listeleniyor" width="900">

</div>

> **Ön sürüm.** Altı fazın tamamı bitti ve entegrasyon, yük ve tarayıcı testleriyle doğrulandı. Henüz etiketli bir sürüm yok. Ayrıntı: [Proje durumu](#proje-durumu).

**Sorun.** "Grubun üyeleri klasörü, dolayısıyla içindeki bütün belgeleri görebilir, ama Teo göremez." Her uygulama bu kuralı kendi kodunda yazar ve birinin neden erişebildiğini sonradan kimse söyleyemez. Wayleave gerçekleri ilişki, kuralları şema olarak saklar ve bütün uygulamalar adına yanıt verir. Fikir Google Zanzibar'dan geliyor, ama tek bir ekibin işletebileceği boyutta.

**Göz atmaya değer:**

- **Her yanıtın bir nedeni var.** "Evet", kullanıcıya giden ilişkileri sıralar; "hayır", kimin nerede engellendiğini söyler. Konsol bunu bir yol olarak çizer ([ADR-0005](docs/adr/0005-permissions-and-cycles.md)).
- **Geri alınan erişim gerçekten geri alınır.** Her yazma bir belirteç döndürür. Bu belirteci taşıyan kontrol, hangi örneğe giderse gitsin ve bellekte ne olursa olsun daha eski bir durumu kullanmaz. Bir test erişimi tekrar tekrar kaldırıp hemen ikinci örneğe sorar ([ADR-0006](docs/adr/0006-consistency-is-chosen-per-question.md)).
- **Şema yürürlüğe girmeden denenir.** Ön izleme, örnek kontrolleri gerçek ilişkiler üzerinde hem eski hem yeni şemayla yanıtlar ve değişen sonuçları gösterir. Bu arada başkası şemayı değiştirdiyse yeni şema yürürlüğe girmez ([ADR-0013](docs/adr/0013-a-schema-is-tried-before-it-is-used.md)).
- **"Bilmiyorum" hiçbir zaman "evet" değildir.** Sınıra takılmak, kesinti ya da kontrol sırasında temizlenen bir durum ayrı birer hatadır. Java istemcisi hepsinde erişimi reddeder ([ADR-0011](docs/adr/0011-a-client-library-that-fails-closed.md)).
- **İç içe 20 klasör 43 ms yerine 1,3 ms.** Kontrolün gerek duyduğu her şeyi tek bir özyinelemeli sorgu okur, kurallar ise düz Java'da kalır. Yalnızca SQL kullanan çözümle karşılaştırıldı, SQL'in daha hızlı olduğu sayılar da raporda ([ADR-0015](docs/adr/0015-one-query-reads-what-a-check-needs.md)).
- **Denetim günlüğünü veritabanı yazar.** Tetikleyiciler her değişikliği, onu yapan anahtarla kaydeder. Çalışan servisin rolü günlüğe kayıt ekleyemez, kayıt değiştiremez ve silemez ([ADR-0014](docs/adr/0014-the-database-writes-the-audit-log.md)).
- **Rastgele şemalara ikinci bir göz.** Özellik testleri, içinde döngüler de olan şemalar ve ilişkiler üretir ve servisi yalnızca test için yazılmış basit bir değerlendiriciyle karşılaştırır.

## Demo

<img src="docs/images/demo.webp" alt="Konsol kaydı: kit yol haritasını görebiliyor, yeni bir şema deneniyor ve 24 örnek kontrolün 4'ünü değiştiriyor, onay adımından sonra yürürlüğe giriyor ve aynı kontrol reddediliyor" width="900">

Kayıt, çalışan bir yığına bağlı gerçek konsolu gösteriyor. Kit bir klasörde engelli, ama yürürlükteki şema buna bakmıyor. Ön izleme daha iyi bir şemanın neyi değiştireceğini gösteriyor. Şema yürürlüğe girince aynı soru başka bir yanıt alıyor.

## Özellikler

- **İlişkiler.** `document:roadmap#viewer@group:design#member`: kullanıcılar, grup içinde gruplar, klasör içinde klasörler. Ön koşullarla, ya hep ya hiç yazılan toplu değişiklikler.
- **Şema dili.** Türler, ilişkiler ve izinler; birleşim, kesişim, hariç tutma ve üst nesneden devralma. Hatalar satır ve sütunla bildirilir.
- **Kontrol, açma, listeleme.** Bu kullanıcı yapabilir mi? Kimler yapabilir (ağaç olarak)? Bu kullanıcı hangi kaynakları, bu kaynağı hangi kullanıcılar görebilir? Listeler sayfa sayfa gelir ve hep aynı duruma dayanır.
- **Soruya göre tutarlılık.** En son durum, bir belirteçten eski olmayan durum ya da hız için birkaç saniyelik durum.
- **Süresi dolan ilişkiler.** Cumaya kadar verilen erişim cuma biter, bellekte tutulan yanıtlarda da.
- **İzleme akışı.** Her yazma sırayla ve en az bir kez gelir. Kopan bağlantı son belirteçten devam eder.
- **Şema sürümleri.** Ön izleme ve başkasının değişikliğini ezmeye karşı koruma.
- **Denetim günlüğü.** Kaynağa, özneye, anahtara ve değişiklik türüne göre süzülür.
- **Aynı kurallarla HTTP ve gRPC**, ayrıca Spring Security için `hasPermission` desteği olan bir **Java istemcisi** (Java 21).
- **Kiracılar.** Okuma, yazma ve yönetim için ayrı anahtarlar. Anahtarların yalnızca özeti (hash) saklanır.
- **Web konsolu.** Bunların tamamı için, masaüstünde ve telefonda. Erişimi değiştiren her şey önce onay ister.

Kapsam dışı: kullanıcı girişi, günün saati ya da ağ gibi özniteliklere dayanan kurallar ve birden çok bölgede çalışma.

## Mimari

```mermaid
flowchart LR
  UI["Web konsolu<br/>React + TypeScript"]
  APP["Uygulamanız<br/>Java istemcisi ya da herhangi bir gRPC istemcisi"]
  subgraph Service["Wayleave (Spring Boot, istenen sayıda örnek)"]
    API["HTTP ve gRPC<br/>anahtarlar, roller, kiracılar"]
    SNAP["Durum seçimi<br/>hangi durum yanıtlayabilir"]
    EVAL["Değerlendirme<br/>düz Java kuralları, sınırlar"]
    MEM["Bellekteki yanıtlar<br/>kiracıya ve duruma göre"]
    WATCH["İzleme akışı"]
  end
  PG[("PostgreSQL<br/>revizyonlu ilişkiler,<br/>şemalar, denetim günlüğü")]
  OBS["Prometheus / Tempo / Grafana"]

  UI -- HTTP --> API
  APP -- "kontrol, liste, yazma" --> API
  API --> SNAP --> EVAL
  EVAL <--> MEM
  EVAL -- "tek özyinelemeli sorgu" --> PG
  API -- "yazma: sonraki revizyon" --> PG
  PG -- "sırayla değişiklikler" --> WATCH -- olaylar --> APP
  Service -.-> OBS
```

**Kritik yol: erişim kaldırılıyor ve sonraki kontrol bunu bilmek zorunda**

```mermaid
sequenceDiagram
  participant A as Uygulama
  participant S1 as Örnek 1
  participant S2 as Örnek 2
  participant DB as PostgreSQL
  A->>S1: folder:plans#viewer@user:kit ilişkisini sil
  S1->>DB: kiracıyı kilitle, revizyon 42, günlük kaydı, commit
  S1-->>A: revizyon 42'nin belirteci
  Note over A: belirteci belgeyle birlikte saklar
  A->>S2: kit document:roadmap belgesini görebilir mi? en az belirteç kadar yeni
  Note over S2: bellekte revizyon 41'e ait bir yanıt var
  S2->>DB: ilişkileri revizyon 42'de oku
  S2-->>A: reddedildi, nedeniyle
```

Veri modeli, değerlendirme ve hata durumları [docs/architecture.md](docs/architecture.md) içinde, gerekçeler [docs/adr/](docs/adr/) altında (İngilizce).

## Garantiler

| Söz | Neden tutulur |
|---|---|
| Bir yazmanın belirteciyle yapılan kontrol, her örnekte o yazmayı görür | Yanıtlar kiracıya ve duruma göre saklanır, bir durum da hiç değişmez ([ADR-0002](docs/adr/0002-one-revision-counter-per-tenant.md), [ADR-0006](docs/adr/0006-consistency-is-chosen-per-question.md)) |
| Bir yanıt, ne kadar sürerse sürsün tek bir durumdan gelir | Bütün sorgular aynı revizyonu okur. O revizyon bu arada temizlendiyse kontrol hata verir ([ADR-0007](docs/adr/0007-old-states-are-forgotten.md)) |
| Bir liste, tek tek kontrollerin izin verdiği şeylerin tam kendisidir | Adayları bulur ve her birini kontrol eder ([ADR-0009](docs/adr/0009-lists-find-candidates-and-check-them.md)) |
| Sınıra takılmak ne izin verir ne reddeder | Kendi kodu olan bir hatadır |
| Günlük kaydı olmayan değişiklik olmaz | Kaydı aynı işlemde bir tetikleyici yazar ([ADR-0014](docs/adr/0014-the-database-writes-the-audit-log.md)) |
| Kayıtlı bir ilişki yürürlükteki şemaya her zaman uyar | Bir ilişkiyi bozacak şema reddedilir ve o ilişki gösterilir |

## Ekran görüntüleri

Örnek veriyle çalışan yığından, ekransız bir tarayıcıyla alındı.

### Reddedildi, hem de nerede

Teo belgeye grup üzerinden ulaşırdı, ama belgede engelli.

![Reddedilen kontrol: teo'nun yolu roadmap belgesinden önce bir engelde bitiyor](docs/images/denied.png)

Yeni şemayla klasördeki engel de sayılır. Yolun kalanı kesik çizgiyle gösterilir.

![Reddedilen kontrol: kit, belgenin üst klasörü launch üzerinde engelli](docs/images/denied-by-folder.png)

### İlişki yok

![Reddedilen kontrol: noor ile roadmap arasında hiçbir bağ yok](docs/images/no-match.png)

### Uzun bir yol

Art arda on dört ilişki. Ortası katlanır, istenince açılır.

![İzin verilen kontrol: on bir iç içe klasör tek adımda katlanmış](docs/images/long-path.png)

### Yanıt yok

Sınıra takılan bir kontrol ne izinlidir ne reddedilmiştir, öyleymiş gibi de görünmez.

![Art arda 25'ten fazla ilişki gerektiği için yanıtsız kalan kontrol](docs/images/limit.png)

### Expand

Bir iznin arkasındaki herkes ve oraya ne üzerinden geldikleri.

![Engelli teo dışında roadmap belgesini görebilen herkesin ağacı](docs/images/expand.png)

### İlişkiler

![Filtreleri ve silme işlemiyle kayıtlı ilişkiler listesi](docs/images/relationships.png)

Silme penceresi ne olacağını sözle anlatır. Odak Cancel düğmesinde başlar.

![Bir ilişki silinmeden önceki onay penceresi](docs/images/delete-dialog.png)

### Şema

Yürürlükteki sürüm ve önceki sürümler, onları yürürlüğe alan anahtarla birlikte.

![Türleriyle şema sürüm 3 ve sürüm geçmişi](docs/images/schema.png)

![24 örnek kontrolle sürüm 4 taslağının düzenleyicisi](docs/images/draft.png)

### Ön izleme

Hangi sonuçlar, neden ve şemanın hangi parçası yüzünden değişiyor.

![Sürüm 4 ön izlemesi: 24 örnek kontrolün 4'ü değişiyor, nedenleri ve şemaya eklenen parçalar](docs/images/preview.png)

![Değişen dört sonucu sıralayan onay penceresi](docs/images/activate-dialog.png)

### İzleme

![Üç yazmanın göründüğü canlı akış](docs/images/watch.png)

### Denetim günlüğü

![Zaman, değişiklik, ilişki, anahtar ve revizyonla denetim günlüğü](docs/images/audit.png)

### Anahtarlar

![Rolleriyle API anahtarları listesi](docs/images/keys.png)

### Salt okunur anahtar

Yalnızca okuyabilen bir anahtara başka işlem sunulmaz.

![Okuma anahtarıyla ilişkiler sayfası, işlem düğmeleri yok](docs/images/reader.png)

### Giriş

![API anahtarı isteyen ve örnek kiracıyı öneren giriş sayfası](docs/images/sign-in.png)

### Telefon

<p>
  <img src="docs/images/check-phone.png" alt="Telefonda bir kontrol, yol yukarıdan aşağıya" width="300">
  <img src="docs/images/preview-phone.png" alt="Telefonda şema ön izlemesi" width="300">
</p>

## Modüller

| Modül | İçerik |
|---|---|
| `domain` | Şema dili, ilişkiler ve sınırlarıyla değerlendirme. Yalnızca JDK'ya bağlı |
| `api` | `.proto` dosyası ve ondan üretilen kod |
| `server` | HTTP ve gRPC, SQL, kiracılar, tutarlılık ve bellek. Kimin kimi çağırabileceğini mimari testler denetler |
| `client` | Java uygulamaları için kitaplık, varsa Spring Security ile |
| `web` | Konsol. API türleri [docs/openapi.json](docs/openapi.json) dosyasından üretilir, dosyanın güncelliğini bir test korur |

## Teknolojiler

| Alan | Seçim |
|---|---|
| Dil | Java 25 (istemci: Java 21), TypeScript |
| Servis | Spring Boot 4.2, Spring Security, gRPC, `JdbcClient` ile açık SQL |
| Veri | PostgreSQL 18, Flyway |
| Bellek | Her örnekte Caffeine, ortak önbellek yok ([neden](docs/adr/0006-consistency-is-chosen-per-question.md)) |
| Konsol | React 19, Vite, TanStack Query, düz CSS |
| İzlenebilirlik | Micrometer, OpenTelemetry, Grafana |
| Testler | JUnit, jqwik, Testcontainers, ArchUnit, Vitest, Playwright, k6 |

## Hızlı başlangıç

**Gerekenler:** Docker ve Docker Compose.

```sh
git clone https://github.com/ayberkaarda/Wayleave.git
cd Wayleave
docker compose up --build --wait
```

http://localhost:8090 adresini açıp "Open the sample tenant" seçin. API http://localhost:8080 adresinde, belgesi http://localhost:8080/docs adresinde, gRPC 9090 numaralı portta.

İkinci kiracı boştur. Ona bir şema verip sorun:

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

Yanıt nedenini de söyler (boş alanlar burada çıkarıldı):

```json
{"allowed": true, "revision": 2, "token": "wt_...", "explanation": {
  "question": "document:roadmap#view", "rule": "parent->view - banned", "allowed": true, "because": [
    {"question": "document:roadmap#parent->view", "allowed": true, "path": ["document:roadmap#parent@folder:plans"], "because": [
      {"question": "folder:plans#view", "rule": "viewer", "allowed": true, "because": [
        {"question": "folder:plans#viewer", "allowed": true, "path": ["folder:plans#viewer@group:design#member", "group:design#member@user:anna"]}]}]},
    {"question": "document:roadmap#banned", "allowed": false}]}}
```

Bir yazmadan daha eski olmaması gereken kontrol, onun belirtecini taşır:

```json
{"resource": "document:roadmap", "permission": "view", "subject": "user:anna",
 "consistency": {"mode": "AT_LEAST", "token": "wt_..."}}
```

`docker compose down -v` her şeyi durdurur ve veriyi siler.

## Bir Java uygulamasında

Spring Security ile izin bir ek açıklamadır (annotation):

```java
@Configuration
@EnableMethodSecurity // without it nobody looks at the annotations
class Security {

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
}

@GetMapping("/documents/{id}")
@PreAuthorize("hasPermission(#id, 'document', 'view')")
public Document document(@PathVariable String id) { ... }
```

Servis yanıt vermezse erişim reddedilir. Her yazma ayrıca bir akıştan da gelir, örneğin bir arama dizinini güncel tutmak için:

```java
client.watch(lastToken, event -> index.apply(event.changes(), event.token()));
```

Başka diller için istemciler [authorization.proto](api/src/main/proto/wayleave/v1/authorization.proto) dosyasından üretilebilir:

```sh
grpcurl -plaintext -import-path api/src/main/proto -proto wayleave/v1/authorization.proto \
  -H "$KEY" -d '{"resource": "document:roadmap", "permission": "view", "subject": "user:anna"}' \
  localhost:9090 wayleave.v1.Authorization/Check
```

## İzlenebilirlik

```sh
WAYLEAVE_TELEMETRY=true docker compose --profile observability up --build --wait
```

http://localhost:3000 adresindeki Grafana'da Wayleave adlı bir pano var: yanıtın kaynağına göre kontroller, gecikme, reddedilen ve başarısız istekler, değişiklikler.

<img src="docs/images/grafana.png" alt="Hafif yük altında Grafana panosu: saniyedeki kontroller, bellekten yanıtlananların payı, gecikme yüzdelikleri, koda göre hatalar ve ilişki değişiklikleri" width="900">

Ayarlar, ölçümler ve sorun çıktığında yapılacaklar: [docs/operations.md](docs/operations.md).

## Ölçümler

`load/run.sh` bir yığını 219.610 ilişkiyle doldurur, API'yi k6 ile yükler ve her kontrolü olması gereken yanıtla karşılaştırır. Yanlış yanıt ve başarısız istek olmadı. Başka işler de yapan tek bir masaüstü bilgisayarda üç turun ortancası:

| Senaryo | 1 istemciyle p50 | 32 istemciyle istek/s |
|---|---:|---:|
| İç içe 5 klasör, bellekte değil | 1,6 ms | 4.334 |
| İç içe 20 klasör, bellekte değil | 2,4 ms | 2.167 |
| 1.000 grup, bellekte değil | 4,9 ms | 1.168 |
| Arada yazmalar varken yinelenen sorular, birkaç saniyelik durum yeterli | 0,6 ms | 11.355 |
| Aynısı, ama her zaman en son durum | 1,7 ms | 2.437 |
| 1 ilişki yazma | 2,8 ms | 330 |

Yöntem, aralıklar, yüzdelikler, özyinelemeli SQL ile karşılaştırma ve sayıları sınırlayan etkenler: [docs/benchmarks.md](docs/benchmarks.md).

## Testleri çalıştırma

```sh
./gradlew build                        # servis ve istemci: biçim, statik analiz, bütün testler; Docker gerekir
cd web && pnpm install
pnpm lint && pnpm test && pnpm build   # konsol
pnpm e2e                               # çalışan yığına karşı konsol
```

`scripts/smoke.sh` çalışan bir yığını dışarıdan denetler.

## CI

Her pull request şu işlerden geçmek zorunda:

| İş | Denetledikleri |
|---|---|
| `build` | Uyarıları hata sayan Error Prone, biçim, gerçek PostgreSQL ile birim, özellik ve entegrasyon testleri |
| `web` | Türler, lint, biçim, bileşen testleri, üretim derlemesi |
| `stack` | Dışarıdan Compose yığını: duman testi, masaüstü ve telefonda erişilebilirlik denetimli tarayıcı testleri, her yanıtı denetleyen kısa yük testi |
| `dependencies` | İki derlemenin kilitli bağımlılıklarında bilinen açıklar |

## Güvenlik notları

- `docker-compose.yml` içindeki anahtarlar ve parolalar örnektir. Başka yerde kullanmayın.
- Demo yığınının konsolu örnek kiracının anahtarını herkese verir. Bunu kapatmak için `WAYLEAVE_SAMPLE_KEY` değişkenini boş bırakın. Demo dışında konsolu kendi giriş sisteminizin arkasına koyun ([ADR-0016](docs/adr/0016-the-console-uses-a-key-like-any-client.md)).
- Servis; geçmiş durumları, denetim günlüğünü ve tabloları değiştiremeyen bir veritabanı rolüyle çalışır. Şema geçişleri başka bir rolle, ayrı bir süreçte yapılır.
- Compose portları yalnızca yerel adreste açar. Sağlık ve ölçüm uçları, dışarı açılmayan ayrı bir porttadır. Anahtarlar bir başlıkta taşındığı için servisin önüne TLS koyun.

## Proje durumu

| Faz | Kapsam | Durum |
|---|---|---|
| 1 | İlişkiler, kiracılar, şema, doğrudan ve grup kontrolleri | Bitti |
| 2 | Hesaplanan izinler, devralma, hariç tutma, expand, açıklamalar | Bitti |
| 3 | Tutarlılık belirteçleri, bellekteki yanıtlar, eski durumların temizliği | Bitti |
| 4 | Listeler, izleme akışı, süre sonu, gRPC, Java istemcisi | Bitti |
| 5 | Şema ön izlemesi, denetim günlüğü, izlenebilirlik, yük testleri | Bitti |
| 6 | Web konsolu | Bitti |

### Bilinen sınırlar

- Bir kiracının yazmaları sırayla yapılır. Farklı kiracılar birbirini beklemez.
- Bellekteki yanıtlar tek bir duruma aittir. En son durumu isteyen kontrollerde sık yazma bu yanıtların ömrünü kısaltır.
- Bir kontrol art arda en fazla 25 ilişki izler. Daha fazlası hatadır.
- Ön izleme, seçtiğiniz en fazla 50 örnek kontrolü karşılaştırır. Diğerleri hakkında bir şey söylemez.
- Geçmiş durumlar bir saat okunabilir. Denetim günlüğü her değişikliği saklar ve eski kayıtları silen bir şey yoktur.
- Denetim günlüğü kişiyi değil anahtarı gösterir. Her kişiye ayrı bir anahtar verin.

## Proje yapısı

```
domain/       şema dili, ilişkiler, değerlendirme
api/          gRPC tanımı
server/       servis, veritabanı geçişleri ve testleri
client/       Spring Security destekli Java kitaplığı
web/          konsol
deploy/       Grafana panosu
load/         k6 senaryoları
scripts/      örnek veri ve duman testi
docs/         mimari, işletim, ölçümler, kararlar
```

## Belgeler

Belgeler İngilizcedir.

| Belge | İçerik |
|---|---|
| [docs/architecture.md](docs/architecture.md) | Veri modeli, revizyonlar, değerlendirme, tutarlılık, kiracılar, hata durumları |
| [docs/operations.md](docs/operations.md) | Portlar, ayarlar, ölçümler ve sorun çıktığında yapılacaklar |
| [docs/benchmarks.md](docs/benchmarks.md) | Yük testleri: yöntem, sayılar ve onları sınırlayan etkenler |
| [docs/adr/](docs/adr/) | Karar kayıtları |

## Katkı

Issue ve pull request'ler memnuniyetle karşılanır. Önce yukarıdaki testleri çalıştırın. API değişikliği yeni bir `docs/openapi.json` ve `web` içinde `pnpm api` ister; eksikse bir test bunu söyler. `main` dalındaki veritabanı geçişleri asla düzenlenmez.

## Lisans

[MIT Lisansı](LICENSE) ile yayımlanmıştır.
