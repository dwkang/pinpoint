import {
  FilteredMapType as FilteredMap,
  GetScatter,
  SCATTER_DATA_TOTAL_KEY,
  ScatterDataByAgent,
} from '@pinpoint-fe/ui/src/constants';

const getScatterChartedData = (dotList: number[], from: number) => {
  return {
    x: from + dotList[0],
    y: dotList[1],
    type: dotList[4] === 1 ? 'success' : 'failed',
    hidden: dotList[5] === 0,
  };
};

const getFilterMapScatterChartedData = (
  dotList: number[],
  from: number,
  transactionId: number,
  collectorAcceptTime: number,
  agentId: string,
) => {
  return {
    ...getScatterChartedData(dotList, from),
    transactionId,
    collectorAcceptTime,
    agentId,
  };
};

export const getScatterData = (
  newData?: GetScatter.Response | FilteredMap.ScatterData,
  prevData?: ScatterDataByAgent,
  // this for filtermap
  option?: { isFilterMap?: boolean },
): ScatterDataByAgent => {
  // Server addresses and agent IDs can also be names such as "constructor".
  const curr: ScatterDataByAgent['curr'] = Object.create(null);
  const acc: ScatterDataByAgent['acc'] = Object.assign(Object.create(null), prevData?.acc);
  curr[SCATTER_DATA_TOTAL_KEY] = [];
  acc[SCATTER_DATA_TOTAL_KEY] ??= [];

  if (newData?.scatter) {
    for (const dot of newData.scatter.dotList ?? []) {
      const agentMetaData = newData.scatter.metadata[dot[2]];
      const instance = agentMetaData[3] ?? agentMetaData[0];
      const scatterData = option?.isFilterMap
        ? getFilterMapScatterChartedData(
            dot,
            newData.from,
            dot[3],
            agentMetaData[2],
            agentMetaData[1],
          )
        : getScatterChartedData(dot, newData.from);

      curr[SCATTER_DATA_TOTAL_KEY].push(scatterData);
      acc[SCATTER_DATA_TOTAL_KEY].push(scatterData);
      if (instance !== SCATTER_DATA_TOTAL_KEY) {
        (curr[instance] ??= []).push(scatterData);
        (acc[instance] ??= []).push(scatterData);
      }
    }
  }

  return {
    curr,
    acc,
    dateRange:
      newData && 'complete' in newData && newData.complete ? [newData.from, newData.to] : undefined,
  };
};
