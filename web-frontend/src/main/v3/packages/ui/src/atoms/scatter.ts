import { atom } from 'jotai';

import {
  FilteredMapType as FilteredMap,
  GetScatter,
  ScatterDataByAgent,
} from '@pinpoint-fe/ui/src/constants';
import { getScatterData, getMergedKeys } from '@pinpoint-fe/ui/src/utils';

const scatterDataRootAtom = atom<ScatterDataByAgent>(getScatterData());

export const scatterDataAtom = atom(
  (get) => {
    return get(scatterDataRootAtom);
  },
  (get, set, newData?: GetScatter.Response) => {
    if (newData) {
      const prevData = get(scatterDataRootAtom);
      const result = getScatterData(newData, prevData);
      set(scatterDataRootAtom, result);
      return result.curr;
    } else {
      set(scatterDataRootAtom, getScatterData());
    }
  },
);

const scatterDataByApplicationKeyRootAtom = atom<{ [key: string]: ScatterDataByAgent } | undefined>(
  undefined,
);

export const scatterDataByApplicationKeyAtom = atom(
  (get) => {
    return get(scatterDataByApplicationKeyRootAtom);
  },
  (get, set, newData: FilteredMap.ApplicationScatterData | undefined) => {
    if (newData) {
      const prevData = get(scatterDataByApplicationKeyRootAtom);
      const mergedKeys = newData ? getMergedKeys(prevData, newData) : undefined;
      const resultData = mergedKeys?.reduce((acc, key) => {
        const prevScatterData = prevData?.[key];
        const newScatterData = newData[key]
          ? getScatterData(newData[key], prevScatterData, { isFilterMap: true })
          : prevScatterData;
        return {
          ...acc,
          [key]: newScatterData,
        };
      }, {});
      set(scatterDataByApplicationKeyRootAtom, resultData);
    } else {
      set(scatterDataByApplicationKeyRootAtom, undefined);
    }
  },
);
