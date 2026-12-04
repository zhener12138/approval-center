DELETE FROM ticket_grab_record;
DELETE FROM ticket_event;
DELETE FROM ticket_comment;
DELETE FROM ticket_attachment;
DELETE FROM ticket;
UPDATE agent SET current_load = 0;
INSERT INTO ticket (id, tenant_id, ticket_no, title, content, category, priority, status, pool_id, owner_id, sla_due_at, grab_expire_at, version, created_at, updated_at, finished_at) VALUES
 (1,1,'T20261203A001','客户要求退运费','订单 A10023 商品完好但被收了两笔运费，要求退回多收部分。','refund',1,2,1,NULL,NOW()+INTERVAL 2 HOUR,NULL,0,NOW(),NOW(),NULL),
 (2,1,'T20261203A002','物流三天未更新','单号 SF7788 停在「已揽收」三天，客户催件，需要核实是否丢件。','logistics',1,2,1,NULL,NOW()+INTERVAL 2 HOUR,NULL,0,NOW(),NOW(),NULL),
 (3,1,'T20261203A003','发票抬头开错','客户需要重开增值税专用发票，原抬头少了一个字。','refund',2,2,1,NULL,NOW()+INTERVAL 2 HOUR,NULL,0,NOW(),NOW(),NULL),
 (4,1,'T20261203A004','商品破损要求换货','外包装压扁，内部陶瓷杯碎裂，客户已上传照片。','refund',1,2,1,NULL,NOW()+INTERVAL 2 HOUR,NULL,0,NOW(),NOW(),NULL),
 (5,1,'T20261203A005','退款到账慢','客户三天前申请退款，银行流水仍未到账，要求查进度。','refund',2,2,1,NULL,NOW()+INTERVAL 2 HOUR,NULL,0,NOW(),NOW(),NULL),
 (6,1,'T20261203A006','账号被锁定','客户连续输错密码导致账号锁定，需要人工解锁。','account',1,2,2,NULL,NOW()+INTERVAL 2 HOUR,NULL,0,NOW(),NOW(),NULL),
 (7,1,'T20261203A007','收不到验证码','手机号 138****2211 收不到短信验证码，怀疑被运营商拦截。','network',2,2,2,NULL,NOW()+INTERVAL 2 HOUR,NULL,0,NOW(),NOW(),NULL),
 (8,1,'T20261203A008','APP 闪退','iOS 17 打开订单详情页必闪退，版本 3.2.1。','network',1,2,2,NULL,NOW()+INTERVAL 2 HOUR,NULL,0,NOW(),NOW(),NULL),
 (9,1,'T20261203A009','优惠券无法使用','满 200 减 30 的券在结算页提示不可用，但商品金额已达标。','account',2,2,2,NULL,NOW()+INTERVAL 2 HOUR,NULL,0,NOW(),NOW(),NULL),
 (10,1,'T20261203A010','重复扣款','客户支付时点击两次，被扣了两笔，需要核实并退回。','refund',1,2,1,NULL,NOW()+INTERVAL 2 HOUR,NULL,0,NOW(),NOW(),NULL);
