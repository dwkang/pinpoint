import { Transaction } from '@pinpoint-fe/ui/src/constants';
import { VirtualizedDataTable, VirtualizedDataTableProps } from '../../DataTable';
import { transactionListTableColumns } from '.';
import { useTimezone, useTransactionSearchParameters } from '@pinpoint-fe/ui/src/hooks';
import {
  convertParamsToQueryString,
  getTransactionListPath,
  getTransactionTableUniqueKey,
  NODE_CATEGORY_QUERY,
} from '@pinpoint-fe/ui/src/utils';
import { useNavigate } from 'react-router';
import { useSetAtom } from 'jotai';
import { transactionInfoCallTreeFocusId } from '@pinpoint-fe/ui/src/atoms';

export interface TransactionListTableProps extends Pick<
  VirtualizedDataTableProps<Transaction, unknown>,
  'onClickRow'
> {
  data?: Transaction[];
}

export const TransactionListTable = ({ data, ...props }: TransactionListTableProps) => {
  const navigate = useNavigate();
  const { transactionInfo, searchParameters, application, withFilter, serviceName, isLlmNode } =
    useTransactionSearchParameters();
  const [timezone] = useTimezone();
  const setCallTreeFocusId = useSetAtom(transactionInfoCallTreeFocusId);

  const columns = transactionListTableColumns(application, timezone, serviceName);

  return (
    <VirtualizedDataTable
      enableSorting
      enableColumnResizing
      tableClassName="text-xs hover:[&>thead>tr]:bg-background [&>thead>tr]:bg-background [&_td]:p-1.5"
      rowClassName={(row) => {
        if (
          getTransactionTableUniqueKey(row.original, isLlmNode) ===
          getTransactionTableUniqueKey(transactionInfo, isLlmNode)
        ) {
          return row.original.exception ? 'bg-rose-100' : 'bg-muted';
        }
        return row.original.exception ? 'bg-rose-50' : '';
      }}
      data={data || []}
      scrollToIndex={(rows) =>
        rows.findIndex(
          (r) =>
            getTransactionTableUniqueKey(r.original, isLlmNode) ===
            getTransactionTableUniqueKey(transactionInfo, isLlmNode),
        )
      }
      columns={columns}
      columnSorting={[{ id: 'elapsed', desc: true }]}
      onClickRow={(row) => {
        setCallTreeFocusId('');

        const rowData = row.original;
        // serviceName을 다시 실어야 화면 안에서 이동해도 serviceName이 계속 실린다.
        const path = getTransactionListPath(application, undefined, serviceName);
        navigate(
          `${path}?${convertParamsToQueryString({
            from: searchParameters.from,
            to: searchParameters.to,
            dragInfo: searchParameters.dragInfo,
            transactionInfo: JSON.stringify({
              agentId: rowData.agentId,
              spanId: rowData.spanId,
              traceId: rowData.traceId,
              focusTimestamp: rowData.collectorAcceptTime,
              path: rowData.application,
              // a span can call the same model more than once: the start tells its calls apart
              ...(isLlmNode ? { startTime: rowData.startTime } : {}),
            }),
            withFilter: withFilter ? 'true' : 'false',
            [NODE_CATEGORY_QUERY]: searchParameters[NODE_CATEGORY_QUERY],
          })}`,
        );
      }}
      {...props}
      // enableMultiRowSelection={enableMultiRowSelection}
      // onChangeRowSelection={(datas) => {
      // setSqlSelectedSummaryDatas(datas);
      // }}
    />
  );
};
