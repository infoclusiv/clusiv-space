const assert = require('node:assert/strict');
const fs = require('node:fs');
const html = fs.readFileSync(__dirname + '/index.html', 'utf8');
const moduleText = html.split('<script type="module">')[1].split('</script>')[0];
const rules = moduleText.slice(moduleText.indexOf('const REC_DAYS'),moduleText.indexOf('let calendarCreateAnchor'));
const key = moduleText.slice(moduleText.indexOf('function calendarDateKey'),moduleText.indexOf('function calendarDays'));
const {firstScheduledTime, projectedOccurrences, afterCompletion, yearlyDay, windowAlarmTime} = new Function(rules + key +
  'return {firstScheduledTime, projectedOccurrences, afterCompletion, yearlyDay, windowAlarmTime}')();
const at = (month,day,hour=9) => new Date(2026,month-1,day,hour).getTime();
const weekly = {recurrenceType:'WEEKLY',dateTimeMillis:at(12,14),recurrenceDaysOfWeek:'2,4,w2',recurrenceTimes:'2-09:00,4-14:00'};
const days = Array.from({length:17},(_,i)=>new Date(at(12,14+i,0)));
assert.deepEqual(projectedOccurrences(weekly,days,days[0]).map(x=>x.dateTimeMillis),[at(12,16,14),at(12,28),at(12,30,14)]);
assert.equal(firstScheduledTime({...weekly,dateTimeMillis:at(12,17)}),at(12,28));
const month = (rule,base=at(12,1),day=0)=>firstScheduledTime({recurrenceType:'MONTHLY',dateTimeMillis:base,recurrenceDaysOfWeek:rule,recurrenceDayOfMonth:day});
assert.equal(month('nth:3:6'),at(12,18));
assert.equal(month('nth:2:5'),at(12,10));
assert.equal(month('nth:1:2'),at(12,7));
assert.equal(month('nth:5:6',at(2,1)),at(5,29));
assert.equal(month('nth:6:6'),at(12,25));
assert.equal(month('',at(2,1),31),at(2,28));
const periodic = {recurrenceType:'ONCE',dateTimeMillis:at(12,1),recurrenceDaysOfWeek:'after:7'};
assert.equal(afterCompletion(periodic,at(12,18,20)),at(12,25));
assert.equal(afterCompletion({...periodic,includeOnHolidays:false},at(12,18,20)),at(12,26));
assert.deepEqual(projectedOccurrences(periodic,days,days[0]),[]);
const interval = {recurrenceType:'DAILY',dateTimeMillis:at(12,14,23),recurrenceDaysOfWeek:'interval:120'};
assert.equal(firstScheduledTime(interval,at(12,15,1)),at(12,15,3));
assert.deepEqual(projectedOccurrences(interval,days.slice(0,2),days[0]).map(x=>x.dateTimeMillis),
  Array.from({length:12},(_,i)=>at(12,15,1+2*i)));
assert.equal(firstScheduledTime({...interval,recurrenceDaysOfWeek:'interval:15'}, interval.dateTimeMillis), interval.dateTimeMillis+900000);
console.log('Desktop recurrence tests passed');

const twice = {recurrenceType:'MONTHLY',recurrenceDaysOfWeek:'m2',recurrenceDayOfMonth:9,dateTimeMillis:at(2,9),recurrenceTimes:'18:00,09:00'};
const dates = [new Date(at(2,9,0)),new Date(at(3,9,0)),new Date(at(4,9,0))];
assert.deepEqual(projectedOccurrences(twice,dates,dates[0]).map(x=>x.dateTimeMillis),[at(2,9,18),at(4,9),at(4,9,18)]);
assert.equal(firstScheduledTime({...twice,dateTimeMillis:at(2,9,12)}),at(2,9,18));
assert.equal(month('nth:2:2,m2',at(2,15)),at(4,13));
const everyOther={...twice,recurrenceType:'DAILY',recurrenceDaysOfWeek:'d2'};
assert.deepEqual(projectedOccurrences(everyOther,[9,10,11].map(d=>new Date(at(2,d,0))),dates[0]).map(x=>x.dateTimeMillis),[at(2,9,18),at(2,11),at(2,11,18)]);

const feb = (year,day,hour=9)=>new Date(year,1,day,hour);
const yearly = {...twice,recurrenceDaysOfWeek:'m12',recurrenceDayOfMonth:29,dateTimeMillis:+feb(2028,29)};
const febDays=[feb(2028,29,0),feb(2029,28,0),feb(2032,28,0),feb(2032,29,0)];
assert.deepEqual(projectedOccurrences(yearly,febDays,febDays[0]).map(x=>x.dateTimeMillis),
  [+feb(2028,29,18),+feb(2029,28),+feb(2029,28,18),+feb(2032,29),+feb(2032,29,18)]);
const fallback = {...yearly,dateTimeMillis:+feb(2029,28)};
assert.equal(yearlyDay(fallback,feb(2029,28,12)),29);
assert.equal(yearlyDay(fallback,feb(2029,15)),15);
assert.equal(yearlyDay(null,feb(2027,9)),9);

const limited = {...interval,dateTimeMillis:at(12,14,0),recurrenceDaysOfWeek:"interval:60@08:00-23:00"};
assert.equal(firstScheduledTime(limited,at(12,14,6)),at(12,14,8));
assert.equal(firstScheduledTime(limited,at(12,14,22)),at(12,14,23));
assert.equal(firstScheduledTime(limited,at(12,14,23)),at(12,15,8));
assert.equal(firstScheduledTime({...limited,includeOnHolidays:false},at(12,24,23)),at(12,26,8));
assert.equal(firstScheduledTime({...limited,recurrenceDaysOfWeek:"interval:45@08:00-23:00"},at(12,14,8)),at(12,14,8)+2700000);
assert.deepEqual(projectedOccurrences(limited,days.slice(0,1),days[0]).map(i=>i.dateTimeMillis),Array.from({length:16},(_,i)=>at(12,14,8+i)));
const overnight={...limited,recurrenceDaysOfWeek:"interval:180@22:00-02:00"};
assert.equal(firstScheduledTime(overnight,at(12,14,22)),at(12,15,1));
assert.equal(firstScheduledTime(overnight,at(12,15,1)),at(12,15,22));

assert.equal(windowAlarmTime(limited,at(12,15,0)),null);
assert.equal(windowAlarmTime(limited,at(12,15,8)+15000),at(12,15,8));
assert.equal(windowAlarmTime(overnight,at(12,15,1)),at(12,15,1));
assert.equal(windowAlarmTime(overnight,at(12,15,2)),null);
