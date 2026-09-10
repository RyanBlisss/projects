# ===============================
# file: exercise_model.py
# PyTorch temporal model over 10xD sequences
# ===============================
from dataclasses import dataclass
from typing import Tuple

import torch
import torch.nn as nn
import torch.nn.functional as F


@dataclass
class ModelConfig:
    in_dim: int
    num_classes: int
    conv_channels: int = 128
    gru_hidden: int = 128
    dropout: float = 0.2


class TemporalNet(nn.Module):
    def __init__(self, cfg: ModelConfig):
        super().__init__()
        self.cfg = cfg
        C = cfg.conv_channels
        self.conv1 = nn.Conv1d(cfg.in_dim, C, kernel_size=3, padding=1)
        self.bn1 = nn.BatchNorm1d(C)
        self.conv2 = nn.Conv1d(C, C, kernel_size=3, padding=1)
        self.gru = nn.GRU(
            input_size=C,
            hidden_size=cfg.gru_hidden,
            num_layers=1,
            batch_first=True,
            bidirectional=True,
        )
        self.attn = nn.Linear(cfg.gru_hidden * 2, 1)
        self.head = nn.Sequential(
            nn.LayerNorm(cfg.gru_hidden * 2),
            nn.ReLU(),
            nn.Dropout(cfg.dropout),
            nn.Linear(cfg.gru_hidden * 2, cfg.num_classes),
        )

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        """
        x: [B, T, D]
        """
        x = x.transpose(1, 2)  # [B, D, T]
        x = F.gelu(self.bn1(self.conv1(x)))
        x = F.gelu(self.conv2(x))
        x = x.transpose(1, 2)  # [B, T, C]
        y, _ = self.gru(x)  # [B, T, 2H]
        w = torch.softmax(self.attn(y).squeeze(-1), dim=1)  # [B, T]
        pooled = (y * w.unsqueeze(-1)).sum(dim=1)  # [B, 2H]
        out = self.head(pooled)
        return out
