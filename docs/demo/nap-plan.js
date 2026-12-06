// Resolve time inputs against the current simulated overnight session.
function napClockTime(value, after) {
  if (!/^([01]\d|2[0-3]):[0-5]\d$/.test(value)) return null;
  const [h,m]=value.split(':').map(Number), day=1440;
  return after + ((h*60+m-after%day+day)%day);
}
const NAP_LIMIT_MINUTES=10*60;
function resolveNap(plan,now,alarm,lastMinute) {
  const start=plan.startMode==='now'?now:plan.start;
  if (!Number.isInteger(start)||start<now||start>lastMinute)
    return {error:'Choose a start time within the remaining simulator session.'};
  let end;
  if(plan.endMode==='duration'){
    if(!/^\d{1,3}$/.test(String(plan.minutes)))return {error:'Enter a whole number of minutes.'};
    end=start+Number(plan.minutes);
  }else if(plan.endMode==='alarm'){
    if(!alarm||alarm.time!==plan.end||alarm.source!==plan.source)
      return {error:'The selected alarm has changed or is unavailable. Choose a new end time.'};
    end=alarm.time;
  }else end=plan.end;
  if(!Number.isInteger(end)||end<=start)return {error:'Choose an end time after the start.'};
  if(end-start>NAP_LIMIT_MINUTES){
    if(plan.endMode==='alarm')return {error:'That alarm is more than 10 hours after the start. Choose a later start or an earlier alarm.'};
    return {error:plan.endMode==='end'?'That end time is more than 10 hours after the start. Choose an earlier end.':'Naps can run for up to 10 hours.'};
  }
  if(end>lastMinute)return {error:'This preview clock ends at 12:00 noon. Choose an earlier end.'};
  return {start,end,minutes:end-start};
}
