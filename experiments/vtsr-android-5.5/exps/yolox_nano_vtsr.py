from pathlib import Path

from yolox.exp.default.yolox_nano import Exp as NanoExp


class Exp(NanoExp):
    def __init__(self):
        super().__init__()
        self.exp_name = "yolox_nano_vtsr_5_5"
        self.seed = 42
        self.num_classes = 6
        self.input_size = (640, 640)
        self.test_size = (640, 640)
        self.random_size = (20, 20)
        self.mosaic_prob = 0.5
        self.enable_mixup = False
        self.data_dir = str((Path(__file__).resolve().parents[1] / "dataset" / "yolox6-full").resolve())
        self.train_ann = "instances_train2017.json"
        self.val_ann = "instances_val2017.json"
        self.test_ann = "instances_test2017.json"
        self.max_epoch = 100
        self.warmup_epochs = 3
        self.no_aug_epochs = 10
        self.eval_interval = 5
        self.print_interval = 50
        self.data_num_workers = 2
        self.save_history_ckpt = True
        self.early_stopping = True
        self.early_stopping_min_epochs = 20
        self.early_stopping_patience = 10
        self.early_stopping_min_delta = 0.001
        self.output_dir = str((Path(__file__).resolve().parents[1] / "output" / "training").resolve())

