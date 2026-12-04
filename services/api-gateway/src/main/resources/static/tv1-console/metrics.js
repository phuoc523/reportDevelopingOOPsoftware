'use strict';
// Match Micrometer counter and sum by their identical label set. Missing or
// reset series make interval measurements unavailable, not artificially zero.
const Tv1Metrics = (() => {
  function parse(text) {
    const series = new Map();
    let uptime = null;
    for (const line of text.split('\n')) {
      const up = line.match(/^process_uptime_seconds(?:\{[^}]*\})?\s+([0-9.eE+-]+)(?:\s|$)/);
      if (up && Number.isFinite(Number(up[1]))) uptime = Number(up[1]);
      const match = line.match(/^spring_cloud_gateway_requests_seconds_(count|sum)(\{[^}]*\})?\s+([0-9.eE+-]+)(?:\s|$)/);
      if (!match) continue;
      const value = Number(match[3]);
      if (!Number.isFinite(value) || value < 0) continue;
      const key = match[2] || '';
      const row = series.get(key) || {};
      row[match[1]] = value;
      series.set(key, row);
    }
    let count = 0, sum = 0;
    for (const row of series.values()) {
      if (!Number.isFinite(row.count) || !Number.isFinite(row.sum)) return null;
      count += row.count; sum += row.sum;
    }
    return series.size ? {series,count,sum,uptime} : null;
  }
  function interval(previous, current) {
    if (!previous || !current || previous.uptime === null || current.uptime === null || current.uptime < previous.uptime) return null;
    let count = 0, sum = 0;
    for (const key of previous.series.keys()) if (!current.series.has(key)) return null;
    for (const [key, row] of current.series) {
      const old = previous.series.get(key) || {count:0,sum:0};
      if (row.count < old.count || row.sum < old.sum) return null;
      count += row.count-old.count; sum += row.sum-old.sum;
    }
    return {count,meanMs: count > 0 ? sum/count*1000 : null};
  }
  return {parse,interval};
})();
if (typeof module !== 'undefined' && module.exports) module.exports = Tv1Metrics;
