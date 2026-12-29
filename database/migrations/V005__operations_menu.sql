ALTER TABLE park_pass_record ADD KEY idx_park_pass_lane (tenant_id,project_id,lane_id,historical,id);
ALTER TABLE park_device_command ADD KEY idx_park_command_lane (tenant_id,project_id,lane_id,command_type,id);

INSERT INTO system_menu
(id,name,permission,type,sort,parent_id,path,icon,component,component_name,status,visible,keep_alive,always_show) VALUES
(1500080,'实时监控','',1,3,1500000,'monitor','ep:monitor','','',0,b'1',b'1',b'1'),
(1500081,'收费工作台','parking:workbench:query',2,1,1500080,'workbench','ep:monitor','parking/workbench/index','ParkingWorkbench',0,b'1',b'1',b'1'),
(1500082,'实时通行记录','parking:passage:query',2,2,1500080,'realtime','ep:tickets','parking/realtime/index','ParkingRealtime',0,b'1',b'1',b'1'),
(1500090,'运营报表','',1,8,1500000,'reports','ep:data-analysis','','',0,b'1',b'1',b'1'),
(1500091,'项目运营统计','parking:dashboard:query',2,1,1500090,'dashboard','ep:trend-charts','parking/dashboard/index','ParkingDashboard',0,b'1',b'1',b'1');

INSERT INTO system_role_menu (role_id,menu_id,tenant_id) VALUES
(1500001,1500080,1),(1500001,1500081,1),(1500001,1500082,1),(1500001,1500090,1),(1500001,1500091,1),
(1500002,1500080,1),(1500002,1500081,1),(1500002,1500082,1),(1500002,1500090,1),(1500002,1500091,1),
(1500003,1500080,1),(1500003,1500081,1),(1500003,1500082,1),(1500003,1500090,1),(1500003,1500091,1),
(1500004,1500090,1),(1500004,1500091,1),
(1500005,1500080,1),(1500005,1500082,1),(1500005,1500090,1),(1500005,1500091,1),
(1500006,1500080,1),(1500006,1500081,1),(1500006,1500082,1),(1500006,1500090,1),(1500006,1500091,1),
(1500007,1500080,1),(1500007,1500082,1),(1500007,1500090,1),(1500007,1500091,1);
