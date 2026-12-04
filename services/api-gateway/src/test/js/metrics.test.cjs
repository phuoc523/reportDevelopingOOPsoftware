'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const m = require('../../main/resources/static/tv1-console/metrics.js');
const sample = (count,sum,uptime=100) => 'process_uptime_seconds '+uptime+'\nspring_cloud_gateway_requests_seconds_count{routeId="identity"} '+count+'\nspring_cloud_gateway_requests_seconds_sum{routeId="identity"} '+sum+'\n';
test('cumulative and interval averages use seconds converted to ms', () => {
  const a=m.parse(sample(10,2,100)), b=m.parse(sample(12,3,105));
  assert.equal(a.sum/a.count*1000,200);
  assert.deepEqual(m.interval(a,b),{count:2,meanMs:500});
});
test('reject missing pairs and reset counters', () => {
  assert.equal(m.parse('spring_cloud_gateway_requests_seconds_count 10'),null);
  assert.equal(m.interval(m.parse(sample(10,2)),m.parse(sample(1,1,101))),null);
  assert.equal(m.interval(m.parse(sample(10,2)),m.parse(sample(10,2,1))),null);
});
test('zero delta is no sample, not zero latency', () => {
  assert.deepEqual(m.interval(m.parse(sample(10,2)),m.parse(sample(10,2,101))),{count:0,meanMs:null});
});
test('new route series included; disappearing series invalidate interval',()=>{
  const a=m.parse(sample(10,2));
  const b=m.parse(sample(12,3,105)+'spring_cloud_gateway_requests_seconds_count{routeId="order"} 1\nspring_cloud_gateway_requests_seconds_sum{routeId="order"} 0.5\n');
  assert.deepEqual(m.interval(a,b),{count:3,meanMs:500});
  assert.equal(m.interval(b,m.parse(sample(13,4,106))),null);
});
