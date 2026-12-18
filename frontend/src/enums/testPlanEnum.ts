export enum testPlanTypeEnum {
  ALL = 'ALL',
  TEST_PLAN = 'TEST_PLAN',
  GROUP = 'GROUP',
}

export enum RunMode {
  SERIAL = 'SERIAL', // 串行
  PARALLEL = 'PARALLEL', // 并行
}

export enum TestPlanStatusEnum {
  PREPARED = 'PREPARED', // 未开始
  UNDERWAY = 'UNDERWAY', // 进行中
  COMPLETED = 'COMPLETED', // 已完成
  ARCHIVED = 'ARCHIVED', // 已归档
}
