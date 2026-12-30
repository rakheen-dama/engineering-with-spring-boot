package com.engineeringwithspringboot.jobscheduler.systemtests.support;

import com.engineeringwithspringboot.jobscheduler.gateway.GatewayApplication;
import com.engineeringwithspringboot.jobscheduler.outside.OutsideApplication;
import com.engineeringwithspringboot.jobscheduler.schedule.ScheduleApplication;
import com.engineeringwithspringboot.jobscheduler.worker.WorkerApplication;

/** What can run in a system, in the order it starts. Some services have several instances. */
public enum Node {

    OUTSIDE(Service.OUTSIDE),
    WORKER(Service.WORKER), WORKER_2(Service.WORKER),
    SCHEDULE(Service.SCHEDULE), SCHEDULE_2(Service.SCHEDULE), SCHEDULE_3(Service.SCHEDULE),
    GATEWAY(Service.GATEWAY);

    public enum Service {

        OUTSIDE(OutsideApplication.class, OutsideApplication.CONFIG_NAME),
        WORKER(WorkerApplication.class, WorkerApplication.CONFIG_NAME),
        SCHEDULE(ScheduleApplication.class, ScheduleApplication.CONFIG_NAME),
        GATEWAY(GatewayApplication.class, GatewayApplication.CONFIG_NAME);

        final Class<?> main;
        final String configName;

        Service(Class<?> main, String configName) {
            this.main = main;
            this.configName = configName;
        }
    }

    final Service service;

    Node(Service service) {
        this.service = service;
    }
}
