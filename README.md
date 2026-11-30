# Closet

closet.example.test: try outfits on a look-alike before wearing or buying them.

The owner's **twin** is an AI picture of someone with their build and looks, drawn from a written description
(no photo of the owner ever leaves the server). A **look** is the twin standing in a place, wearing the pieces
picked from the wardrobe. Every look in a place starts from the same picture of the twin there and changes only
the clothes, so two looks compare like two photos taken a minute apart.

## How a picture is made

- Cloudflare's own image model (FLUX.2 klein, 4B) on your Cloudflare account, through the small Worker in
  `cloudflare/worker.js` ("closet-ai"): the account's API token may not call the models itself. `cloudflare/deploy.sh`
  uploads it (run on the VPS as root).
- Cloudflare gives 10,000 "neurons" of model use a day for free, counted from midnight UTC, and refuses more
  after that: nothing is ever charged. A look costs about 110, so roughly 80 looks a day. The page shows what is left.
- The words sent are in `ai/Prompts.java`. The small model follows a garment's *words* for its colour more than
  its picture, so each garment's words name its colours plainly.

## Where things live

| What | Where |
|---|---|
| Wardrobe, places, looks, today's use | PostgreSQL database `closet` |
| Every picture | `/opt/closet/data/pictures` (shared by both running copies) |
| Worker address and token | `/root/.secrets/closet.env` (`CLOSET_AI_URL`, `CLOSET_AI_TOKEN`) |

The owner's description and any ready-made twin pictures are handed over on the server, never in this code:
put `words.txt` and `*.jpg` in `/opt/closet/data/twin-inbox/` and restart; they are taken in once.

## Who may do what

`closet:view` sees the closet and its pictures; `closet:edit` makes pictures and changes things. The owner holds both.

## Build

    ./gradlew clean build --parallel

Java 25, Spring Boot 4. The tests use an in-memory database and a stand-in for Cloudflare.
