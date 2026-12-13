# Yahoo Finance fixtures

Real responses, one per endpoint the app uses, as the spec requires. They were fetched by the app
itself (debug build, `RecordingHttp`) on the CI emulator during smoke run
https://github.com/zoubinho/finance-widget-android/actions/runs/49106041954 (commit 9d9a97e),
on Sunday 13 Dec 2026 around 11:56 UTC, so the equity sessions in them are Friday 11 Dec.

| File | Request |
|---|---|
| `chart-AAPL-1d.json` | `GET query1 /v8/finance/chart/AAPL?range=1d&interval=5m&includePrePost=false` (200) |
| `chart-AAPL-1y.json` | `GET query1 /v8/finance/chart/AAPL?range=1y&interval=1d&includePrePost=false` (200) |
| `chart-D05.SI-1d.json` | `GET query1 /v8/finance/chart/D05.SI?range=1d&interval=5m&includePrePost=false` (200; 11 null closes) |
| `chart-NOTAREALSYMBOLX-1d.json` | `GET query1 /v8/finance/chart/NOTAREALSYMBOLX?range=1d&interval=5m&includePrePost=false` (404) |
| `spark.json` | `GET query1 /v7/finance/spark?symbols=%5EGSPC,D05.SI,BTC-USD&range=1d&interval=5m` (200, no crumb needed) |
| `search.json` | `GET query2 /v1/finance/search?q=dbs&quotesCount=10&newsCount=0` (200) |

To refresh them, run `tools/widget_smoke_test.sh` (or the CI workflow) and copy files from
`http-log/` in the results.
