-- Smoke test for V1__init.sql. Expect exactly 14 ERROR lines (marked EXPECT-ERROR) and net_weight_kg = 15000.
INSERT INTO weighbridge(code,name) VALUES ('WB1','Main');
INSERT INTO weighbridge(code,name) VALUES ('WB2','Second');
INSERT INTO weight_capture(event_id,weighbridge_id,weight_kg,captured_at,payload_hash) VALUES
 ('00000000-0000-0000-0000-00000000000d',1,5000,now(),repeat('d',64)),
 ('00000000-0000-0000-0000-00000000000e',2,6000,now(),repeat('e',64));
INSERT INTO weight_capture(event_id,weighbridge_id,weight_kg,captured_at,payload_hash) VALUES
 ('00000000-0000-0000-0000-00000000000a',1,27000,now(),repeat('a',64)),
 ('00000000-0000-0000-0000-00000000000b',1,12000,now(),repeat('b',64)),
 ('00000000-0000-0000-0000-00000000000c',1,9000,now(),repeat('c',64));

\echo --- open ticket and link first capture
INSERT INTO weighing_ticket(weighbridge_id,vehicle_no,opened_at) VALUES (1,'BR01AB1234',now());
INSERT INTO ticket_capture VALUES (1,1,'00000000-0000-0000-0000-00000000000a');

\echo --- EXPECT-ERROR 1: second open ticket, same vehicle
INSERT INTO weighing_ticket(weighbridge_id,vehicle_no,opened_at) VALUES (1,'BR01AB1234',now());
\echo --- EXPECT-ERROR 2: lowercase plate
INSERT INTO weighing_ticket(weighbridge_id,vehicle_no,opened_at) VALUES (1,'br01ab1234',now());

\echo --- close ticket 1 with second capture in one transaction (must succeed)
BEGIN;
INSERT INTO ticket_capture VALUES (1,2,'00000000-0000-0000-0000-00000000000b');
UPDATE weighing_ticket SET status='CLOSED', closed_at=now() WHERE id=1;
COMMIT;
SELECT id, first_weight_kg, second_weight_kg, net_weight_kg, status FROM ticket_summary WHERE id=1;

\echo --- EXPECT-ERROR 3: close ticket with only one linked capture (fails at COMMIT)
INSERT INTO weighing_ticket(weighbridge_id,vehicle_no,opened_at) VALUES (1,'MH12AB1234',now());
INSERT INTO ticket_capture SELECT id,1,'00000000-0000-0000-0000-00000000000c' FROM weighing_ticket WHERE vehicle_no='MH12AB1234';
BEGIN;
UPDATE weighing_ticket SET status='CLOSED', closed_at=now() WHERE vehicle_no='MH12AB1234';
COMMIT;

\echo --- correct vehicle_no on a CLOSED ticket and back (must succeed)
UPDATE weighing_ticket SET vehicle_no='BR01AB1299' WHERE id=1;
UPDATE weighing_ticket SET vehicle_no='BR01AB1234' WHERE id=1;
INSERT INTO audit_log(ticket_id,action,old_value,new_value,reason,actor) VALUES (1,'PLATE_CORRECTION','BR01AB1234','BR01AB1299','test','smoke');
\echo --- cancel a CLOSED ticket (must succeed, keeps closed_at)
UPDATE weighing_ticket SET status='CANCELLED', cancelled_at=now() WHERE id=1;
SELECT id, status, closed_at IS NOT NULL AS kept_closed_at FROM weighing_ticket WHERE id=1;
\echo --- same vehicle may open a new ticket after cancel (must succeed)
INSERT INTO weighing_ticket(weighbridge_id,vehicle_no,opened_at) VALUES (1,'BR01AB1234',now());

\echo --- EXPECT-ERROR 4: capture reused by another ticket
INSERT INTO ticket_capture SELECT id,1,'00000000-0000-0000-0000-00000000000a' FROM weighing_ticket WHERE vehicle_no='BR01AB1234' AND status='OPEN';
\echo --- EXPECT-ERROR 5: seq 3
INSERT INTO ticket_capture SELECT id,3,'00000000-0000-0000-0000-00000000000d' FROM weighing_ticket WHERE vehicle_no='BR01AB1234' AND status='OPEN';

\echo --- EXPECT-ERROR 6: edit a captured weight
UPDATE weight_capture SET weight_kg = 1 WHERE event_id='00000000-0000-0000-0000-00000000000a';
\echo --- photo_key may be set (must succeed)
UPDATE weight_capture SET photo_key = 'p/a.jpg' WHERE event_id='00000000-0000-0000-0000-00000000000a';
\echo --- EXPECT-ERROR 7: delete a capture
DELETE FROM weight_capture WHERE event_id='00000000-0000-0000-0000-00000000000b';
\echo --- EXPECT-ERROR 8: bad payload hash
INSERT INTO weight_capture(event_id,weighbridge_id,weight_kg,captured_at,payload_hash) VALUES (gen_random_uuid(),1,100,now(),'xyz');

\echo --- EXPECT-ERROR 9: link a capture from another weighbridge
INSERT INTO ticket_capture SELECT id,1,'00000000-0000-0000-0000-00000000000e' FROM weighing_ticket WHERE vehicle_no='BR01AB1234' AND status='OPEN';
\echo --- EXPECT-ERROR 10: link to a cancelled ticket
INSERT INTO ticket_capture VALUES (1,1,'00000000-0000-0000-0000-00000000000d');
\echo --- EXPECT-ERROR 11: change vehicle_no of a cancelled ticket
UPDATE weighing_ticket SET vehicle_no='KA01AB9999' WHERE id=1;
\echo --- vehicle_no of an OPEN ticket may be corrected (must succeed)
UPDATE weighing_ticket SET vehicle_no='BR01AB5678' WHERE vehicle_no='BR01AB1234' AND status='OPEN';
\echo --- EXPECT-ERROR 12: update audit_log
UPDATE audit_log SET reason='x';
\echo --- EXPECT-ERROR 13: delete audit_log
DELETE FROM audit_log;
\echo --- EXPECT-ERROR 14: absurd weight
INSERT INTO weight_capture(event_id,weighbridge_id,weight_kg,captured_at,payload_hash) VALUES (gen_random_uuid(),1,2000000,now(),repeat('f',64));
