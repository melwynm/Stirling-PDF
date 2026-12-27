import { BaseParameters } from '@app/types/parameters';
import { useBaseParameters, BaseParametersHook } from '@app/hooks/tools/shared/useBaseParameters';

export interface CreatePortfolioParameters extends BaseParameters {
  coverTitle: string;
}

export const defaultParameters: CreatePortfolioParameters = {
  coverTitle: '',
};

export type CreatePortfolioParametersHook = BaseParametersHook<CreatePortfolioParameters>;

export const useCreatePortfolioParameters = (): CreatePortfolioParametersHook => {
  return useBaseParameters({
    defaultParameters,
    endpointName: 'create-portfolio',
  });
};
