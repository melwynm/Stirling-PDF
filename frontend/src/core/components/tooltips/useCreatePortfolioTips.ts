import { useTranslation } from 'react-i18next';
import { TooltipContent } from '@app/types/tips';

export const useCreatePortfolioTips = (): TooltipContent => {
  const { t } = useTranslation();

  return {
    header: {
      title: t('createPortfolio.tooltip.header.title', 'About PDF Portfolios'),
    },
    tips: [
      {
        title: t('createPortfolio.tooltip.description.title', 'What it does'),
        description: t(
          'createPortfolio.tooltip.description.text',
          'Puts your files, whatever their type, whole inside one PDF. Open the result to browse the files and view or save any of them.'
        ),
      },
      {
        title: t('createPortfolio.tooltip.olderReaders.title', 'Older readers'),
        description: t(
          'createPortfolio.tooltip.olderReaders.text',
          "Readers that don't support portfolios show a cover page with the files attached."
        ),
      },
    ],
  };
};
