"""In tóm tắt benchmarkData.json (Bench.kt). Dùng: python tools/bench_summary.py <file.json> [nhãn]"""
import json, sys
d = json.load(open(sys.argv[1], encoding="utf-8"))
for b in d["benchmarks"]:
    for k, m in b["metrics"].items():
        print(f"{b['name']:8} {k:24} median {m['median']:.1f}  min {m['minimum']:.1f}  max {m['maximum']:.1f}")
    for k, m in b.get("sampledMetrics", {}).items():
        print(f"{b['name']:8} {k:24} P50 {m['P50']:.1f}  P90 {m['P90']:.1f}  P99 {m['P99']:.1f}")
